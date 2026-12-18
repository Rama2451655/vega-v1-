# Companion mode (beat loneliness)

Settings > "Companion (beat loneliness)" switch. First time ON opens the registration popup:
your name, who to talk to (Amma, Nana, Brother, Sister, Girlfriend, Boyfriend), their name, their profession, and the conversation language
(English, Telugu, Hindi, Tamil, Kannada, Malayalam, Marathi, Bengali, Gujarati, Punjabi, Urdu).
Cancel = the switch stays off. Edit / Forget our chats / Delete my data buttons appear after registering.

Files
- core/companion/CompanionStore.kt  profile + encrypted private history + character prompts + safety rules
- ui/components/CompanionDialog.kt  the switch card and the registration popup
- AiEngineRouter / NexaLiveVoiceClient / OpenAiEngine  use the character prompt while the mode is on
- VegaViewModel  AI reads the private history; every real AI reply is remembered; wipe-all also deletes companion data
- VegaApplication  attaches the store at start-up

Privacy and safety
- Profile and chat memory encrypted with an Android Keystore AES-GCM key (never leaves the phone).
- No account, no server, no sync: nothing can reach another person's phone through the app.
- Reply cache is OFF in companion mode; canned replies ("hi", "who are you", mood lines) are OFF too.
- Only the last 30 turns plus the character prompt are sent to the AI, only to write the current reply.
- Persona fields are cleaned (letters, digits, basic punctuation) so they cannot inject instructions.
- Prompt rules: honest about being an AI if sincerely asked, no guilt-tripping/jealousy, wholesome romance (never sexual),
  encourages real-life connection, crisis response with Tele-MANAS 14416 / 1800-891-4416 and 112, never asks for passwords/OTP/PIN.
- Add the backup-off settings in MANIFEST_CHECKLIST.md (manifest is not in the zip).

Language
- The chosen language is saved in the encrypted profile, tells the AI to speak ONLY that language (in its own script), and sets the
  app's speech-recognition and spoken-voice language (languageTag) when the mode starts or the language changes.
- Saying "switch to English/Hindi/Telugu" also updates the companion language.
- Tamil, Kannada, Malayalam, Marathi, Bengali, Gujarati, Punjabi and Urdu need the phone's speech recogniser and voice for that language installed.

Adult romantic talk (opt-in)
- Girlfriend / Boyfriend only. A tick box in the registration popup, NOT ticked by default: "I am 18 or older and I want adult romantic and flirty talk".
- Off: wholesome and affectionate, never sexual. On: openly flirty, passionate and sensual in words, tasteful, no graphic or explicit sex.
- Always: respects "stop", stops romance at once if the person seems under 18, never possessive or pressuring. Saved encrypted with the profile; reset if another character is chosen.

Age rules
- Registration asks: your name, your age, who to talk to, their name, their profession, language.
- Minimum age 13 (registration is blocked below that). Age is self-declared; the app cannot verify it.
- 13 to 17: Girlfriend and Boyfriend are locked (not offered); Amma, Nana, Brother, Sister only. No romantic, flirty or sexual talk at all; the AI is told it is talking to a teenager.
- 18 and over: Girlfriend / Boyfriend are available, with the optional (default unticked) adult romantic tick box.
- A saved profile with no age (older build) asks to register again.

Daily check-ins (new)
- The character reaches out four times a day (phone's local time): 5:30 am wake-up, 7:55 am breakfast, 1:00 pm lunch, 8:00 pm dinner.
- Each is a real exact alarm (works with the app closed, re-armed daily, restored after reboot). It arrives through the existing AutoWishReceiver, so no new manifest entry.
- The line is written by the AI in the character's own voice and chosen language (Amma shows a mother's love and invites you to call). Offline: a built-in line (English, Hindi, Telugu).
- No notification: the app opens (even on the lock screen), the character SAYS the question aloud and then listens, so you just answer and the conversation continues. Skipped during a phone call. Needs "Display over other apps" for the app; without it a notification is shown instead so the check-in is not lost. The question is saved to the private history so the character understands your answer. Wholesome, never repeats private chat details.
- Settings > Companion: "Daily check-ins" switch (on by default after registering) and a "Call <name>" button. The call opens the hands-free voice conversation with the character.
- Amma: can talk about any topic (studies, work, money, health, friends, fears, festivals...), listens without judging, welcomes you warmly when you call.
- Needs: POST_NOTIFICATIONS (Android 13+), SCHEDULE_EXACT_ALARM or USE_EXACT_ALARM, RECEIVE_BOOT_COMPLETED. Allow "Alarms & reminders" for the app, and turn off battery optimisation, or Android may delay the 5:30 alarm.

Check-in settings and wake-up repeats (new)
- Settings > Companion > Daily check-ins: tick or untick Wake-up, Breakfast, Lunch, Dinner and tap a time to change it (defaults 5:30 am, 7:55 am, 1:00 pm, 8:00 pm).
- The wake-up repeats every 5 minutes, at most twice more, until you answer the character (any spoken reply stops it). Other check-ins ask once.
- Changing a time or switching one off re-arms the alarms at once.

Good night (new)
- A fifth check-in, default 10:00 pm: the character wishes you good night, asks how your day went, tells you to put the phone down and sleep well, and listens to your answer. It can be switched off or its time changed like the others.

Snooze, weekend wake-up and memory of your answers (new)
- Snooze: answer a check-in with "later", "snooze", "10 more minutes", "not now" (also common Hindi/Telugu words) and the character agrees and asks again in 10 minutes. At most 3 snoozes a day per check-in. Works in the normal voice conversation (not in the Gemini Live "Call" mode).
- Weekends: Settings > Companion > "Wake-up on Saturday & Sunday" gives the wake-up its own time (default 7:00 am) on Saturday and Sunday. Other check-ins keep their one time.
- Memory: when you answer a check-in ("I skipped breakfast", "just had tea"), a short note of your words is kept encrypted on the phone for today and yesterday. The character uses it naturally later (reminds you to eat at lunch after a skipped breakfast, is caring if you slept late). "Forget our chats" and "Delete my data" remove the notes too.

Earbuds, Bluetooth speakers and cold starts (new)
- Speech follows the connected output (phone speaker, wired or Bluetooth earbuds, Bluetooth speaker) like all other speech (USAGE_ASSISTANT).
- Cold start: when the 5:30 alarm has just started the app, the voice engine is waited for (up to 5 s) so the first words are not lost.
- Bluetooth wake-up: an inaudible second is played first so a sleeping speaker/earbuds are awake and routed before the first word (AudioRoute.primeBluetooth).
- Volume: if media volume is below a modest floor (60% wake-up on the phone speaker, 45% meals, 30% in earbuds / Bluetooth) it is lifted to that floor only, then put back after 4 minutes
  (or at next app start) and only if you have not changed it since. Never raised above the floor.
- Listening: in Bluetooth the microphone opens 0.45 s after the last word, so it does not hear the end of her own sentence through the earbuds.
- Do Not Disturb: meals and good night are skipped; the wake-up still plays. In "alarms only / total silence" modes Android itself mutes media sound.
- A phone call (including Bluetooth call mode) is never interrupted.
