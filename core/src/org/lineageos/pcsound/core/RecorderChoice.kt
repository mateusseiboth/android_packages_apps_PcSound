package org.lineageos.pcsound.core

/**
 * Which recorder a person's launcher lists (#777). Google Recorder only runs when installed from the Play Store, so
 * the LineageOS Recorder stays on the system and records before sign-in; it leaves the launcher of a person who
 * has Google's, and comes back when Google's is removed.
 */
object RecorderChoice {
    const val LINEAGE_PACKAGE = "org.lineageos.recorder"
    const val GOOGLE_PACKAGE = "com.google.android.apps.recorder"

    /** Google Recorder refuses to start without it; the google-apps edition declares it (pc-google-apps.xml). */
    const val GOOGLE_FEATURE = "com.google.android.desktop.recorder"

    val PACKAGES = listOf(LINEAGE_PACKAGE, GOOGLE_PACKAGE)

    // Hidden only while Google's can run: otherwise the person would be left with no recorder.
    fun isLineageShown(hasGoogle: Boolean, canGoogleStart: Boolean): Boolean = !(hasGoogle && canGoogleStart)
}
