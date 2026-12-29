package org.lineageos.pcsound

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import org.lineageos.pcsound.core.MeterScale

/**
 * The level of a microphone while the person tests it: the peak of each 50 ms of sound, from 0 (silence, -60 dB
 * and below) to 1 (full scale). It records only while collected (the "Test" button is on), so Android's
 * microphone indicator shows only then. A null device records from Android's choice for the MIC source.
 */
class InputLevelMeter {

    fun observe(device: AudioDeviceInfo?): Flow<Float> = callbackFlow {
        val record = buildRecord()
        if (record == null) {
            close()
            return@callbackFlow
        }
        device?.let(record::setPreferredDevice)
        record.startRecording()
        val reader = Thread({
            val buffer = ShortArray(FRAMES_PER_READ)
            while (!Thread.currentThread().isInterrupted) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) break
                trySend(MeterScale.toLevel(findPeak(buffer, read)))
            }
        }, "PcSoundMeter").apply { start() }
        awaitClose {
            reader.interrupt()
            record.stop()
            // stop() wakes the blocked read; release only once the reader has left it.
            reader.join(JOIN_MS)
            record.release()
        }
    }.flowOn(Dispatchers.IO)

    private fun buildRecord(): AudioRecord? =
        try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(FRAMES_PER_READ * BYTES_PER_FRAME * 4)
                .build()
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not open the microphone for the meter", e)
            null
        }

    private fun findPeak(buffer: ShortArray, count: Int): Int {
        var peak = 0
        for (i in 0 until count) {
            peak = maxOf(peak, abs(buffer[i].toInt()))
        }
        return peak
    }

    private companion object {
        const val TAG = "PcSound"
        const val SAMPLE_RATE = 48_000
        const val BYTES_PER_FRAME = 2
        const val FRAMES_PER_READ = SAMPLE_RATE / 20
        const val JOIN_MS = 500L
    }
}
