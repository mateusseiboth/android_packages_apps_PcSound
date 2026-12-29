# PcSound: sound output and app volume for LineageOS for PCs

A small panel that says where the sound goes and how loud each app is:

- **Output**: the output the whole system plays on. Speakers, headphones in the jack, each display with sound
  (HDMI or DisplayPort, by the monitor's name), USB audio and Bluetooth devices.
- **Apps**: every app that is playing, with its volume slider, a mute button (click the app's icon) and the output
  it plays on: "Same as the system" or one output of its own.

Open it from quick settings (the **Sound** tile, added with the tile editor), from **Settings > Sound > Sound output
and app volume**, or with the intent `org.lineageos.pcsound.action.SOUND_PANEL` (what the status bar and the volume
dialog can call, see "SystemUI").

Default: nothing changes until the person picks something. The system output is Android's own choice, no app has an
output of its own, every app plays at 100%.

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

### App volume and mute

The volume is AudioService's per-app level (frameworks/base, #654, `AudioManager.setPcAppVolume`): a system
VolumeShaper on every player of the app, kept per user in `Settings.Secure` `pc_app_volumes`. The volume panel's
app sliders use the same level, so both always agree. Mute is level 0; clicking the icon again brings back the level
it had (`core/MuteLevel.kt`).

### Linux apps

Linux apps in containers play through PcWayland: one Android player per container, all owned by PcWayland's uid. So
they show as one app, "Linux apps" (PcWayland's label), with one volume and one output for all containers. A volume or an
output per Linux app needs one Android player per PipeWire stream (or a rule by audio session per container), which
the pipe sink does not give today.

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

Logcat tag `PcSound`.
