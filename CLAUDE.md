# PcSound: notes for agents

- No Android build here (`m`, `lunch`, soong, ninja). Static checks only, and none while the owner holds the
  machine for a full OTA. JVMs at -Xmx1.5g or less.
- The owner asked for no tests in this round. Keep the pure logic in `core/` (no Android).
- Names start with an English verb or prefix. Tables over if/else (`OutputGroup`, `OutputLabels`, `GROUP_ICONS`).
- The system output goes through MediaRouter2 (one source of truth with the output switcher and
  `LastMediaOutput`). Never call `setPreferredDeviceForStrategy` from here.
- An app's output is a render mix in the engine's audio policy, only when the output is connected and not in the
  system output's group (`MixPlanner`). Nothing registered while there is no rule.
- The microphone pick is AudioManager capture preset preferences, applied by `InputEngine` at boot and on every
  input change. A Bluetooth headset pick goes to every source, and `InputEngine` makes the headset the communication
  device while an app records (the policy takes SCO input only then, #663); the SCO preference is set only after
  that (`InputPlanner.plan(isCallLinkUp)`), never before. No per-app microphone
  (README says why).
- Microphone sensitivity: PcSound only writes `sys.pc.audio.mic_gain`; the audio HAL (`alsa::InputGain`) applies
  it. Keys must match the HAL's: "mic", "headset", "usb<card>_<device>" (`MicGainKeys`).
- UI text: English in `res/values`, pt-BR in `res/values-pt`; what happened and what to do, no em dash, no
  technical words.
- Commits: small, one topic, English, no AI attribution lines.
