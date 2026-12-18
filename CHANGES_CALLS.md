# Call limit fixes

1. VegaViewModel.onCallActive: removed the 20-minute cap. Voice control (hang up, speaker, mute, hold...) now lasts the whole call.
   Safety net: stops only if the phone reports no call 3 checks in a row.
2. VegaViewModel.onCallRinging: removed the 60-second cap. Listens for answer/reject as long as it rings
   (after 30 s it checks every 2 s that something is still ringing).
3. CallVoice: announcement repeat cap raised from 90 s to 5 min; the ringer-restore timer is now a single
   cancellable timer, so an older call can no longer restore the volume during a newer call.
4. NexaInCallService.hasLiveCall: now ignores a call that is only ringing (as its comment says). Before, a ringing
   phone call made WhatsApp mute/speaker/hang-up go to the phone call and hid the WhatsApp call panel.
5. OfflineDeviceActions.rejectCallFallback: no longer uses endCall() while a call is live (it would hang up the
   LIVE call when a second call rings). Only used when nothing but the ringing call exists.
6. CallController: added stillInCall() / stillRinging() helpers used as safety nets instead of time limits.
