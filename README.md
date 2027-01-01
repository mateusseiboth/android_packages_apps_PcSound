# PcSound: sound output and app volume for LineageOS for PCs

A small panel that says where the sound goes and how loud each app is:

- **Output**: the output the whole system plays on. Speakers, headphones in the jack, each display with sound
  (HDMI or DisplayPort, by the monitor's name), USB audio and Bluetooth devices.
- **Microphone**: the input every app records from. "Chosen by Android" or one microphone: built-in,
  headset, USB microphones and webcams, Bluetooth headsets, HDMI capture inputs. A **Test microphone** button shows
  its level.
- **Apps**: every app that is playing, with its volume slider, a mute button (click the app's icon) and the output
  it plays on: "Same as the system" or one output of its own.
- **Bluetooth speaker**: one switch that makes the PC a Bluetooth speaker. A phone, tablet or computer pairs with
  it and plays its sound through the PC, with the track and previous, play or pause and next in a notification.
  Also a **Bluetooth speaker** tile in quick settings. Off by default and after every restart, unless **Keep on
  after restart** (under the switch, off by default) is on.
- **One recorder in the launcher**: a person who installs Google Recorder from the Play Store stops seeing the
  LineageOS Recorder in their launcher; it comes back when Google Recorder is removed (device issue #777).

Open it from quick settings (the **Sound** tile, added with the tile editor), from **Settings > Sound > Sound output
and app volume**, or with the intent `org.lineageos.pcsound.action.SOUND_PANEL` (what the status bar and the volume
dialog can call, see "SystemUI").

Default: nothing changes until the person picks something. The system output and the microphone are Android's own
choice, no app has an output of its own, every app plays at 100%.

## How each part works

### The system's output

The panel lists Android's system media routes (MediaRouter2, the same list as the output switcher of quick settings
and the media player) and picks one with `MediaRouter2.transferTo`. So the panel, the output switcher and the media
player always show the same output. The route controller in frameworks/base (`AudioManagerRouteController`) makes
the pick the media strategy's preferred device and, for a wired, USB or display output, keeps it by type and address
in `persist.sys.pc.audio.last_output` (`LastMediaOutput`, #317): it is chosen again at boot and whenever that device
comes back. A Bluetooth pick goes back to Android's rule (the last connected device plays), so a headset that
reconnects takes the sound again by itself. A new device plugged in (headphones, a DAC) takes the sound, as in
Android; the picked output comes back when that device goes.

System routes are only visible to an app with `MODIFY_AUDIO_ROUTING`; this app runs as the system uid.

Displays: frameworks/base's `HdmiAudioJackObserver` connects the display output of each "HDMI/DP,pcm=N Jack" that
is on. Before branch `feature-audio-outputs` (frameworks/base) it connected only the display plugged in last, so a
second monitor was not an output at all; with it every display with sound is listed by its monitor name.

### An app's own output

The routing engine (`RoutingEngine`) runs once, in the system user's persistent process. For every app sent to an
output of its own it registers a render mix in one dynamic audio policy (`AudioPolicy`, `AudioMix` with
`ROUTE_FLAG_RENDER`): a mixing rule that matches the app's uid and the media usages (`USAGE_MEDIA`, `USAGE_GAME`,
`USAGE_UNKNOWN`), and the output as the mix's device. The audio policy looks at the mixes before the strategy's
preferred device, so the app plays there and the rest follows the system output. Running players move at once
(the policy re-checks the outputs of its clients when a mix comes or goes). The app's notifications, alarms and
calls keep the system's routing.

The mixes are planned again (`core/MixPlanner.kt`) whenever an output comes or goes, the system output changes, a
package is installed or removed (its uid) or a rule changes, 300 ms after the last of them. A rule gives no mix when:

- its output is not connected: the app plays with the system and goes back to its output when it returns, at boot
  too (the rules live in the system user's device protected storage, `app-outputs.txt`, so they apply before
  anyone signs in);
- its output is the system output already;
- its output shares a stream with the system output (`core/OutputGroup.kt`). A render mix routes the whole stream of
  its output, so the speaker and the headphones of the same sound card, two displays, or two USB devices cannot
  play two different things at once. Such an app follows the system until the system moves to another group.

With no rule left, no audio policy is registered at all.

The panel of each user reaches the engine through `AppOutputProvider` (singleUser, system app id only); each user
sees and changes only the apps of their own user. A rule is kept by package and user, so it survives an update of
the app.

### The microphone

A pick becomes the preferred input of every capture source apps record with
(`AudioManager.setPreferredDeviceForCapturePreset`): `MIC`, `CAMCORDER`, `VOICE_RECOGNITION`,
`VOICE_COMMUNICATION`, `UNPROCESSED` and `VOICE_PERFORMANCE`. The audio policy uses the preferred device of a source
before its own order (`Engine::getDeviceForInputSource`) and keeps the preference while the device is away, so it
is used again as soon as the microphone is plugged back in. A new microphone plugged in does not take over: the pick
stays until the person changes it. While the picked microphone is missing, Android's own order applies.

AudioService does not keep these preferences across a restart, so the engine (`InputEngine`, system user,
persistent) applies the pick again at boot, from `system-input.txt` in its device protected storage, and again
whenever an input comes or goes. It keeps the type, the address and the device's name: a USB microphone's address is
its ALSA card ("card=2;device=0"), whose number can change between boots, so a USB pick not found by address is
found again by type and name (`core/InputChoice.kt`). "Chosen by Android" clears only the preferences the engine set.

A Bluetooth headset's microphone is a normal input too (device issue #663): every source prefers it while its link
is up. It records only over the headset's call link (HFP), and the audio policy takes it, for any source, only while
the communication device is that headset (`Engine::getInputDeviceForAttributes` ignores a SCO preference otherwise,
`isBtScoActive`). So while the headset is the pick, it is connected and some app records a microphone (an
`AudioRecordingCallback`, sources `DEFAULT`, `MIC`, `CAMCORDER`, `VOICE_RECOGNITION`, `VOICE_COMMUNICATION`,
`UNPROCESSED`, `VOICE_PERFORMANCE`; not screen recording), `InputEngine` makes the headset the communication device
(`AudioManager.setCommunicationDevice`). As the system uid it is a privileged client: it wins whenever no call owns
the audio mode, and a call takes over and gives it back. Only then does every source prefer the headset: the
recording starts on the default microphone, moves to the headset, and the Bluetooth stack opens the link when the
stream starts there (SCO managed by audio, HFP software path; device `bluetooth/`). The order matters: a stream that
starts on the headset before it is the communication device makes the stack open the link while HeadsetService has
no virtual call, and it reports the link as failed to the audio service (`isScoAcceptable`). When the last
recording stops, the pick changes or the headset goes away, the engine clears the communication device and A2DP
comes back. While the link is up the headset plays at call quality (the audio policy moves media from A2DP to SCO,
8 or 16 kHz mono, 32 kHz with SWB): the panel says so under the row. LE Audio microphones need no link and are used
like any other input.

The level meter records with `MIC` from the selected microphone (`AudioRecord.setPreferredDevice`; a Bluetooth
headset through the `MIC` preference instead, which `InputEngine` sets once the link is up), 48 kHz mono,
and shows the peak of each 50 ms from -60 dB to full scale. It records only while Test is on, so Android's
microphone indicator shows only then. PcSound runs as the system uid, which holds `RECORD_AUDIO`.

**Sensitivity.** Each microphone that the sound card or the USB module records (built-in, headset jack, USB
microphones and webcams) has a slider under its row, -12 to +24 dB in steps of 1, 0 (unchanged) by default. The gain
is kept per microphone in `mic-gains.txt` (system user, device protected storage), with the microphone's name so a
USB microphone keeps it under another card number, and applies to every recording from it whether it is the picked
one or not. `InputEngine` writes the gains of the connected microphones to `sys.pc.audio.mic_gain` at boot and
whenever an input comes or goes or a gain changes, as "key:dB" pairs named the way the audio HAL sees the
microphone: "mic" (built-in), "headset" (the sound card's jack), "usb<card>_<device>" (from the address
"card=2;device=0"). The audio HAL (hardware/interfaces `feature-mic-gain`, `alsa::InputGain`) applies it in
software as the last stage of a recording, after the #514 level control and the studio mic, with a peak limiter for
any gain over 0 dB so the sound never clips, and reads the property on every buffer, so a change is heard at once.
The codecs' own gain controls are left alone: they differ on every sound card and pc-audio.sh already sets them to
Linux's levels. Bluetooth and HDMI inputs have no sensitivity (they do not go through that path).

**Per-app microphone: not done.** The audio policy has no render mix for capture (`AudioMix` refuses
`ROUTE_FLAG_RENDER` for recorders) and no uid affinity for inputs. The only way is a loopback injection: a recorders
mix matching the app's uid makes its capture read a remote submix, and PcSound records the chosen microphone and
writes it into that submix for as long as the app records. It works, but it adds latency, breaks the app's echo
cancellation in calls (the echo reference is not on the submix path), keeps PcSound's microphone indicator on, and
needs a recorder running in the system user. Left out until someone needs it.

### App volume and mute

The volume is AudioService's per-app level (frameworks/base, #654, `AudioManager.setPcAppVolume`): a system
VolumeShaper on every player of the app, kept per user in `Settings.Secure` `pc_app_volumes`. The volume panel's
app sliders use the same level, so both always agree. Mute is level 0; clicking the icon again brings back the level
it had (`core/MuteLevel.kt`).

### Linux apps

Linux apps in containers play through PcWayland, all their Android players owned by PcWayland's uid, the system
uid. Android's per-app volume and the playback list's app rows cannot use it (it is also every system sound's), so
the panel lists the Linux sound from PcWayland's `LinuxAudioProvider` (`content://org.lineageos.pcwayland.audio`,
`get_players`, watched through its `/players` URI) and matches each player to the playback list by `player_ids`
against `AudioPlaybackConfiguration.getPlayerInterfaceId()`. A row's volume and mute go to `set_volume` and its
output to `set_output` ("type,address", empty for the system's): PcWayland applies them to that track
(`AudioTrack.setVolume`, `setPreferredDevice`) and keeps them.

- By default each container's default sink is one row, "Linux apps" (PcWayland's label, with the container's name
  when several play), shown while it plays.
- With "Separate volume for each Linux app" on (the switch under the apps, shown while Linux sound plays; it sets
  PcWayland's `Settings.Secure pc_linux_audio_per_app`, on by default), each Linux app plays on an Android player of
  its own and has its own row. PcWayland names it after the app's launcher entry (a Flatpak by its app id, which
  PipeWire reads from the sandbox; any other app by its icon name or binary) and gives the entry's id (`shortcuts`);
  the row shows that entry's icon (PcWayland's `content://org.lineageos.pcwayland.apps/icon/<id>`), else
  PcWayland's. The default sink's row then only shows for sound without a player of its own.

For Linux to see every Android output and input as its own device (headphones, USB DAC, each monitor, each
microphone), PcWayland does not need a routing API from PcSound. An app may route its own tracks: `AudioTrack` and
`AudioRecord.setPreferredDevice(AudioDeviceInfo)` is public API, and the audio policy honors it (explicit routing).
What it takes, in PcWayland and pc-containerd (other session):

1. Watch `AudioManager.getDevices` with an `AudioDeviceCallback` (public). For each output, a FIFO pair per
   container (`<container>.out.<id>`) and a PipeWire pipe sink named after the device; for each input, a pipe source
   (`<container>.in.<id>`). The sink/source called "Android" stays as today and follows the system output and
   microphone (no preferred device), so a Linux app that never picks still follows the panel.
2. One `AudioTrack` per active sink with `setPreferredDevice` to its device, and one `AudioRecord` per active source,
   started only while the Linux side writes or reads (the idle policy already there). The format of each sink can
   come from `AudioDeviceInfo.getSampleRates`/`getChannelCounts` (5.1 and 7.1 on a display that takes them).
3. Then each Linux app picks its device in Linux (pavucontrol, GNOME Settings), and PipeWire mixes per device.

From PcSound, PcWayland only needs the same names the panel shows, so a device reads the same in Linux and in
Android. That can be a read-only call on `AppOutputProvider` (`list_devices`: id = "type,address", name, direction,
rates, channels) behind a signature permission, or simply the naming table of `OutputLabels` copied into PcWayland's
core. Limits that stay: explicit routing follows the same stream rule as the per-app outputs (two devices sharing
one stream, such as the speaker and the headphones of one card, cannot play two Linux streams at once), and a
Bluetooth microphone needs the call link (`AudioManager.setCommunicationDevice`, which PcWayland can call while that
source is open).

### Bluetooth speaker

Requested in device issue #612. The switch (panel or tile, `BluetoothSpeaker`) sets `sys.pc.bt.speaker` to 1 or 0,
waits for the device's `pc-bt-speaker.rc` to apply it and restarts Bluetooth. The rc swaps A2DP source and AVRCP
target for A2DP sink and AVRCP controller (`bluetooth.profile.*`) and gives the PC the class of device of a
loudspeaker (36,4,20); off restores the values of device.mk. The stack reads those properties when its process
starts, and the process is killed at every Bluetooth off, so a restart is enough. When it is turned on, the PC stays
visible for 5 minutes; a device that paired once reconnects without that.

**Keep on after restart** (off by default) sets `persist.sys.pc.bt.speaker_keep`; while it is on, every change of
the mode writes `persist.sys.pc.bt.speaker_at_boot` (1 only while the mode is on, 0 otherwise). The rc sets
`sys.pc.bt.speaker` to 1 when that property is 1, which happens when init loads the persistent properties at boot,
before system_server starts Bluetooth: the stack starts as a speaker, with no restart and no visible window.

The stack itself plays the sound: it decodes SBC or AAC (`btif_a2dp_sink`) and plays it through AAudio in the
Bluetooth process (`btif_avrcp_audio_track`), on the system output picked above, at the media volume. It takes
media focus (`A2dpSinkStreamHandler`), so a local player pauses: the device's `PcBluetoothOverlay` sets
`a2dp_sink_automatically_request_audio_focus`, without which AVRCP Controller paused the phone at every play and the
sink dropped the audio (the first report on #612). The AVRCP controller publishes a media session
(`BluetoothMediaBrowserService`); `SpeakerNotifier` (system user's process, where that session lives) finds it and
posts "Playing from <device>" for every user, with the session attached (the shade's media player) and previous,
play or pause, next and Turn off.

Why the role is swapped and not added: AOSP 17 runs source and sink together when both properties are true
(`btif_av_src_sink_coexist_enabled`), but a device that is source and sink at once (a Linux laptop with PipeWire,
another PC) could then connect in either direction. With the swap, every device that connects plays into the PC.
While the mode is on, headphones and speakers paired to the PC do not play; they come back when it is turned off.
Calls (HFP hands-free) are not part of the mode.

### One recorder in the launcher

Requested in device issue #777. Google Recorder (`com.google.android.apps.recorder`) crashes as a system app, so it
is not bundled: people install it from the Play Store, and the LineageOS Recorder (`org.lineageos.recorder`) stays
on the system so recording works before sign-in. `RecorderSwitch`, in the system user's process (the one process
that runs for every user), disables the LineageOS Recorder's launcher activity for a user while Google Recorder is
installed and enabled for that user, and puts it back to the manifest default when Google's is removed or turned
off (`PackageManager.setComponentEnabledSetting`, `DONT_KILL_APP`). Only the launcher entry goes: the app, its
recordings and the other users' entries stay. It listens to `PACKAGE_ADDED`, `REMOVED`, `REPLACED` and `CHANGED`
of the two packages for all users, checks every user at start and each user at `USER_UNLOCKED`, and does nothing
when the LineageOS Recorder is not installed for the user. It only hides ours when the system declares
`com.google.android.desktop.recorder` (the google-apps edition and add-on, `editions/pc-google-apps.xml` in the
device tree): without it Google Recorder refuses to start and the person would have no recorder. The rule is in
`core/RecorderChoice`. PcSound runs as the system uid, so no permission was added.

## SystemUI

SystemUI is not changed here. The proposal for the status bar's sound icon and the volume dialog to open this panel is
in the report of the feature round of 2026-12-29 (scratchpad `proposal-sound-panel-systemui.md`).

## Checks

No build or tests were allowed when this was written: the code was only read against the tree (APIs, permissions,
audio policy behavior in frameworks/av). To verify on a device:

1. Two outputs (speakers and a USB DAC or a Bluetooth headset). Play music, pick the other output in the panel; the
   quick settings output switcher shows the same pick. Restart: the wired or USB pick is back.
2. Play music in two apps. Send one to the USB DAC while the system stays on the speakers: each plays on its own
   output. `adb shell dumpsys media.audio_policy` lists the mix under "Audio Policy Mix" with the app's uid.
3. Unplug the DAC: that app plays on the speakers; plug it back: it returns to the DAC.
4. Two monitors with sound (needs frameworks/base `feature-audio-outputs`): both are listed by name; picking the other
   one moves the sound.
5. App volume and mute, and the volume panel's app sliders showing the same level.
6. Microphone: pick a USB microphone or webcam, record in any app; `adb shell dumpsys audio` lists it under the
   preferred devices for capture presets, and `dumpsys media.audio_policy` shows the recording on it. Unplug it:
   the built-in one records; plug it back: it is used again. Restart: the pick is still there. Test microphone moves
   the bar when speaking.
7. Sensitivity: move a microphone's slider during a recording; the level changes at once, without a click.
   `getprop sys.pc.audio.mic_gain` shows it, and `logcat -s AHAL_InputGain` says the sensitivity when the recording
   starts and the range and limiter when it stops. At +24 dB, shouting does not clip.
8. Linux apps: play YouTube in Google Chrome installed as a Flatpak: one "Linux apps" row, whose volume and output
   apply to all Linux sound. Turn on "Separate volume for each Linux app": the row becomes "Google Chrome" with
   Chrome's icon, and a second Linux app (a distro package, such as Firefox) gets a row of its own. Their volume,
   mute and output apply only to that app. Turn it off: one "Linux apps" row again.
9. Bluetooth speaker: turn the switch on (the line under it says "Restarting Bluetooth" for a few seconds, then
   what to do). `getprop bluetooth.profile.a2dp.sink.enabled` says true. Pair from an Android phone, an iPhone, and
   a Windows, macOS or Linux laptop: each lists the PC as a speaker and plays through it; the notification shows
   the device and the track, and its buttons work. Turn it off: Bluetooth restarts and headphones paired to the PC
   play again. `adb logcat -s A2dpSinkService A2dpSinkStreamHandler BluetoothMediaBrowserService` on problems.
   With the mode on, turn on "Keep on after restart" and restart the PC: the switch is on and the phone reconnects
   and plays. Turn the mode off and restart: it stays off. Turn the option off: the mode is off after a restart.
10. One recorder (google-apps edition or add-on): `adb install --user 10` an APK with the package
    `com.google.android.apps.recorder` (a dummy is enough). The LineageOS Recorder leaves user 10's launcher and
    `logcat -s PcSound` says "LineageOS Recorder hidden for user 10";
    `adb shell pm query-activities --user 10 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER`
    no longer lists `org.lineageos.recorder`. Another user still has it. `adb uninstall --user 10
    com.google.android.apps.recorder`: the icon comes back ("shown for user 10"). Install it, restart: still hidden.

Logcat tag `PcSound`.
