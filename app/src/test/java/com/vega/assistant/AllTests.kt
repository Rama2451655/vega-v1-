package com.vega.assistant

import com.vega.assistant.ai.AiEngineRouter
import com.vega.assistant.ai.CommandIntent
import com.vega.assistant.ai.DrawAskCommand
import com.vega.assistant.ai.PercentMode
import com.vega.assistant.ai.ScreenAgent
import com.vega.assistant.ai.ScreenQuestionParser
import com.vega.assistant.ai.SleepCommandParser
import com.vega.assistant.ai.SmartCommandParser
import com.vega.assistant.ai.SmartIntent
import com.vega.assistant.ai.SmartTools
import com.vega.assistant.ai.WakeFuzzy
import com.vega.assistant.ai.WakeMatchResult
import com.vega.assistant.core.model.VegaSettings
import com.vega.assistant.service.PaymentGuard
import com.vega.assistant.voice.MediaExtras
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// ---- from CommandParserTest.kt ----
class CommandParserTest {
    private val router = AiEngineRouter()
    private val settings = VegaSettings(assistantName = "Rakshi")

    @Test
    fun matchesNexaWakePhrases() {
        assertTrue(router.matchWakePhrase("Rakshi", settings) is WakeMatchResult.WakeOnly)
        assertTrue(router.matchWakePhrase("Hey Rakshi", settings) is WakeMatchResult.WakeOnly)
        assertTrue(router.matchWakePhrase("Ok Rakshi", settings) is WakeMatchResult.WakeOnly)

        val withCmd = router.matchWakePhrase("Hey Rakshi, open YouTube", settings) as WakeMatchResult.WakeWithCommand
        assertEquals("open YouTube", withCmd.command)
    }

    @Test
    fun parsesAllCoreIntents() {
        assertTrue(router.parseIntent("lock them", settings) is CommandIntent.LockPhone)
        assertTrue(router.parseIntent("open lock", settings) is CommandIntent.UnlockPhone)
        assertTrue(router.parseIntent("answer call", settings) is CommandIntent.AnswerIncomingCall)
        assertTrue(router.parseIntent("reject call", settings) is CommandIntent.RejectIncomingCall)
        assertTrue(router.parseIntent("start typing", settings) is CommandIntent.DictateText)
        assertTrue(router.parseIntent("send", settings) is CommandIntent.SendActiveMessage)
        assertTrue(router.parseIntent("next", settings) is CommandIntent.MediaAction)
        assertTrue(router.parseIntent("go home", settings) is CommandIntent.NavigateHome)
        assertTrue(router.parseIntent("go back", settings) is CommandIntent.NavigateBack)

        val openApp = router.parseIntent("open Spotify", settings) as CommandIntent.OpenApp
        assertEquals("Spotify", openApp.appName)

        val pay = router.parseIntent("pay 250 to Ravi on PhonePe", settings) as CommandIntent.UpiPayment
        assertEquals("250", pay.amount)
        assertEquals("Ravi", pay.recipient)
        assertEquals("PhonePe", pay.appName)
    }

    @Test
    fun parsesUnlockAndWhatsApp() {
        assertTrue(router.parseIntent("unlock phone", settings) is CommandIntent.UnlockPhone)
        val wa = router.parseIntent("open whatsapp vinod", settings) as CommandIntent.WhatsAppAction
        assertEquals("vinod", wa.contactOrPhone)
        val msg = router.parseIntent("whatsapp vinod saying hello", settings) as CommandIntent.WhatsAppAction
        assertEquals("vinod", msg.contactOrPhone)
        assertEquals("hello", msg.message)
        assertTrue(router.parseIntent("open whatsapp", settings) is CommandIntent.OpenApp)
    }

    private fun media(text: String) = router.parseIntent(text, settings) as CommandIntent.MediaAction

    @Test
    fun parsesNextPreviousVariants() {
        for (t in listOf("next", "Next.", "next song", "next song please", "play next", "play the next song",
            "go to next song", "skip", "skip this song", "Rakshi, next track", "hey rakshi next video")) {
            assertEquals(t, "next", media(t).command)
        }
        for (t in listOf("previous", "prev", "previous song", "go to previous song", "play previous", "previous video")) {
            assertEquals(t, "previous", media(t).command)
        }
    }

    @Test
    fun mediaTargetsAreRoutedCorrectly() {
        assertEquals("media", media("next song").target)
        assertEquals("reel", media("next reel").target)
        assertEquals("reel", media("previous short").target)
        assertEquals("any", media("next video").target)
        assertEquals("any", media("next").target)
    }

    @Test
    fun parsesPlayPause() {
        assertEquals("play", media("play").command)
        assertEquals("play", media("resume music").command)
        assertEquals("pause", media("pause").command)
        assertEquals("pause", media("pause the video").command)
        assertEquals("pause", media("stop music").command)
        assertEquals("toggle", media("toggle").command)
    }

    @Test
    fun mediaParserDoesNotHijackOtherCommands() {
        assertTrue(router.parseIntent("go back", settings) is CommandIntent.NavigateBack)
        assertTrue(router.parseIntent("open Spotify", settings) is CommandIntent.OpenApp)
        assertTrue(router.parseIntent("stop", settings) !is CommandIntent.MediaAction)
        assertTrue(router.parseIntent("what is the next planet", settings) !is CommandIntent.MediaAction)
    }

    private fun search(t: String) = router.parseIntent(t, settings) as CommandIntent.SearchInApp

    @Test
    fun parsesGoBackAndGoHomeVariants() {
        for (t in listOf("go back", "Go back.", "back", "press back", "navigate back")) {
            assertTrue(t, router.parseIntent(t, settings) is CommandIntent.NavigateBack)
        }
        for (t in listOf("go home", "Go home.", "home", "home screen", "go to home screen", "press home", "take me home")) {
            assertTrue(t, router.parseIntent(t, settings) is CommandIntent.NavigateHome)
        }
    }

    @Test
    fun parsesOpenAppVariants() {
        for (t in listOf("open chrome", "launch chrome", "open the chrome app", "Open Chrome.")) {
            val i = router.parseIntent(t, settings) as CommandIntent.OpenApp
            assertEquals(t, "chrome", i.appName.lowercase())
        }
    }

    @Test
    fun parsesSearchInAnyApp() {
        search("search cats").also { assertEquals("cats", it.query); assertEquals(null, it.appName) }
        search("search for best phones").also { assertEquals("best phones", it.query); assertEquals(null, it.appName) }
        search("search arijit songs on youtube").also { assertEquals("arijit songs", it.query); assertEquals("youtube", it.appName) }
        search("search youtube for arijit songs").also { assertEquals("arijit songs", it.query); assertEquals("youtube", it.appName) }
        search("open chrome and search for weather today").also { assertEquals("weather today", it.query); assertEquals("chrome", it.appName) }
        search("open spotify then search kesariya").also { assertEquals("kesariya", it.query); assertEquals("spotify", it.appName) }
        search("youtube search cooking videos").also { assertEquals("cooking videos", it.query); assertEquals("youtube", it.appName) }
        search("search cats on the web").also { assertEquals("web", it.appName) }
    }

    @Test
    fun searchDoesNotHijackWhatsAppOrOpen() {
        assertTrue(router.parseIntent("open whatsapp", settings) is CommandIntent.OpenApp)
        assertTrue(router.parseIntent("google chrome", settings) !is CommandIntent.SearchInApp)
    }

    @Test
    fun switchesLanguageByVoice() {
        for (t in listOf("let's continue in english", "continue in english", "speak english", "switch to english",
            "english lo matladu", "ఇంగ్లీష్ లో మాట్లాడు", "change language to english")) {
            val i = router.parseIntent(t, settings) as CommandIntent.SwitchLanguage
            assertEquals(t, "en-IN", i.languageTag)
        }
        for (t in listOf("continue in telugu", "telugu lo matladu", "తెలుగులో మాట్లాడు", "switch to telugu")) {
            val i = router.parseIntent(t, settings) as CommandIntent.SwitchLanguage
            assertEquals(t, "te-IN", i.languageTag)
        }
        for (t in listOf("switch to hindi", "hindi mein bolo", "hindi lo matladu", "हिंदी में बात करो", "స్విచ్ టు హిందీ", "speak hindi")) {
            val i = router.parseIntent(t, settings) as CommandIntent.SwitchLanguage
            assertEquals(t, "hi-IN", i.languageTag)
        }
        for (t in listOf("अंग्रेजी में बोलो", "స్విచ్ టు ఇంగ్లీష్", "english mein bolo")) {
            val i = router.parseIntent(t, settings) as CommandIntent.SwitchLanguage
            assertEquals(t, "en-IN", i.languageTag)
        }
    }

    @Test
    fun languageSwitchDoesNotHijackOtherCommands() {
        assertTrue(router.parseIntent("search english songs", settings) !is CommandIntent.SwitchLanguage)
        assertTrue(router.parseIntent("play english songs", settings) !is CommandIntent.SwitchLanguage)
        assertTrue(router.parseIntent("translate hello to english", settings) !is CommandIntent.SwitchLanguage)
        assertTrue(router.parseIntent("hindi songs play karo", settings) !is CommandIntent.SwitchLanguage)
    }

    @Test
    fun teluguScriptCommandsAreUnderstood() {
        assertTrue(router.parseIntent("ఓపెన్ క్రోమ్", settings) is CommandIntent.OpenApp)
        assertTrue(router.parseIntent("నెక్స్ట్", settings) is CommandIntent.MediaAction)
        assertTrue(router.parseIntent("బ్యాక్", settings) is CommandIntent.NavigateBack)
    }

    @Test
    fun whatsAppStepCommandsAreRecognised() {
        val f = com.vega.assistant.ai.WhatsAppFlow
        assertEquals("hi", f.parseSend("send message hi"))
        assertEquals("ela unnavu", f.parseSend("send message ela unnavu"))
        assertEquals("ela unnavu", f.parseSend("type ela unnavu"))
        assertEquals("hi", f.parseSend("send hi"))
        assertEquals(null, f.parseSend("send hi to dwaraka"))
        assertEquals(null, f.parseSend("send 500 rupees"))
        assertEquals(null, f.parseSend("send message"))
        assertEquals("", f.parseOpenChat("open the first chat"))
        assertEquals("dwaraka", f.parseOpenChat("open chat with dwaraka"))
        assertEquals("dwaraka", f.parseOpenChat("open dwaraka chat"))
        assertEquals(null, f.parseOpenChat("open whatsapp"))
    }

    @Test
    fun hindiCommandsAreUnderstood() {
        assertTrue(router.parseIntent("यूट्यूब खोलो", settings) is CommandIntent.OpenApp)
        assertTrue(router.parseIntent("वापस जाओ", settings) is CommandIntent.NavigateBack)
    }

    @Test
    fun defaultLanguageIsTeluguAndTeluguGreetingMatches() {
        assertEquals("te-IN", com.vega.assistant.core.model.VegaSettings().languageTag)
        assertEquals("Yes", com.vega.assistant.ai.NexaLanguage.greeting("te-IN"))
    }

    @Test
    fun parsesOfflineDeviceCommands() {
        fun dev(t: String) = (router.parseIntent(t, settings) as CommandIntent.Device).action
        assertEquals("flashlight_on", dev("turn on flashlight"))
        assertEquals("flashlight_off", dev("turn off the torch"))
        assertEquals("flashlight_toggle", dev("flashlight"))
        assertEquals("volume_up", dev("volume up"))
        assertEquals("volume_down", dev("decrease volume"))
        assertEquals("volume_mute", dev("mute"))
        val v = router.parseIntent("set volume to 40 percent", settings) as CommandIntent.Device
        assertEquals("volume_set", v.action); assertEquals(40, v.arg)
        assertEquals("brightness_up", dev("increase brightness"))
        assertEquals("panel_wifi", dev("turn on wifi"))
        assertEquals("global_recents", dev("recent apps"))
    }

    @Test
    fun parsesLocalMusic() {
        val m = router.parseIntent("play believer song", settings) as CommandIntent.PlayMusic
        assertEquals("believer", m.query)
        val any = router.parseIntent("play some music on spotify", settings)
        assertTrue(any is CommandIntent.PlayMusic || any is CommandIntent.MediaAction)
        assertTrue(router.parseIntent("take screenshot", settings) is CommandIntent.TakeScreenshot)
        assertTrue(router.parseIntent("split screen youtube and whatsapp", settings) is CommandIntent.SplitScreen)
    }

    @Test
    fun closeAllAppsAndGuidePhrasesParse() {
        for (t in listOf("close all apps", "close all background apps", "clear recent apps")) {
            assertEquals(t, "global_close_all", (router.parseIntent(t, settings) as CommandIntent.Device).action)
        }
        assertTrue(router.parseIntent("unlock phone", settings) is CommandIntent.UnlockPhone)
        assertTrue(router.parseIntent("capture screen", settings) is CommandIntent.TakeScreenshot)
        assertTrue(router.parseIntent("set timer for 5 minutes", settings) is CommandIntent.SetTimer)
        assertTrue(router.parseIntent("set alarm for 6 am", settings) is CommandIntent.SetAlarm)
        assertTrue(router.parseIntent("open camera", settings) is CommandIntent.Device)
        assertTrue(router.matchWakePhrase("Hey Rakshi", settings) is WakeMatchResult.WakeOnly)
    }

    @Test
    fun parsesNaturalMusicPhrasings() {
        for (c in listOf("start playing music", "play music", "resume")) {
            assertEquals(c, "play", (router.parseIntent(c, settings) as CommandIntent.MediaAction).command)
        }
        for (c in listOf("stop music", "stop the music", "music stop", "stop playing music", "stop playing", "Rakshi, stop music")) {
            assertEquals(c, "pause", (router.parseIntent(c, settings) as CommandIntent.MediaAction).command)
        }
        val p = router.parseIntent("start playing believer", settings) as CommandIntent.PlayMusic
        assertEquals("believer", p.query)
    }

    @Test
    fun parsesSleepAndScroll() {
        for (c in listOf("silent", "Rakshi silent", "be silent", "stop listening", "go to sleep", "be quiet")) {
            assertTrue(c, router.parseIntent(c, settings) is CommandIntent.Sleep)
        }
        assertTrue(router.parseIntent("silent mode", settings) !is CommandIntent.Sleep)
        assertEquals(true, (router.parseIntent("scroll down", settings) as CommandIntent.Scroll).fingerUp)
        assertEquals(false, (router.parseIntent("scroll up", settings) as CommandIntent.Scroll).fingerUp)
        assertEquals(true, (router.parseIntent("swipe up", settings) as CommandIntent.Scroll).fingerUp)
        assertEquals(false, (router.parseIntent("hey rakshi swipe down", settings) as CommandIntent.Scroll).fingerUp)
    }

    @Test
    fun wakesOnMoreSpellings() {
        for (n in listOf("raki", "rackshi", "ruksi", "hey ruksi", "ok rackshi")) {
            assertTrue(n, router.matchWakePhrase(n, settings) is WakeMatchResult.WakeOnly)
        }
    }

    @Test
    fun parsesStopTypingAndRepeat() {
        assertTrue(router.parseIntent("stop typing", settings) is CommandIntent.StopDictation)
        assertTrue(router.parseIntent("repeat that", settings) is CommandIntent.RepeatLast)
        assertTrue(router.parseIntent("Rakshi, say that again", settings) is CommandIntent.RepeatLast)
    }

    @Test
    fun parsesPolitePhrasingAndFixes() {
        assertTrue(router.parseIntent("can you please open youtube", settings) is CommandIntent.OpenApp)
        assertEquals("pause", (router.parseIntent("could you stop the music", settings) as CommandIntent.MediaAction).command)
        assertTrue(router.parseIntent("lock the phone", settings) is CommandIntent.LockPhone)
        assertEquals(null, (router.parseIntent("unlock my phone", settings) as CommandIntent.UnlockPhone).spokenPassphrase)
        val wa = router.parseIntent("open whatsapp and send hello to vinod", settings) as CommandIntent.WhatsAppAction
        assertEquals("vinod", wa.contactOrPhone)
        assertEquals("hello", wa.message)
        assertTrue(router.parseIntent("can you hear me", settings) is CommandIntent.AiPrompt)
    }

    @Test
    fun parsesCloseApp() {
        for (c in listOf("close this app", "close the app", "close app", "exit this app", "Rakshi, close the current app", "can you please close this app")) {
            assertTrue(c, router.parseIntent(c, settings) is CommandIntent.CloseApp)
        }
        assertTrue(router.parseIntent("close all apps", settings) is CommandIntent.Device)
    }

    @Test
    fun parsesCloseNamedApp() {
        assertEquals("whatsapp", (router.parseIntent("close whatsapp", settings) as CommandIntent.CloseNamedApp).appName)
        assertEquals("youtube", (router.parseIntent("Rakshi, please close the youtube app", settings) as CommandIntent.CloseNamedApp).appName)
        assertEquals("pause", (router.parseIntent("stop music", settings) as CommandIntent.MediaAction).command)
        assertTrue(router.parseIntent("close this app", settings) is CommandIntent.CloseApp)
    }

    @Test
    fun parsesAlarmTimerNotificationsAndNotes() {
        assertEquals("alarm_dismiss", (router.parseIntent("stop the alarm", settings) as CommandIntent.PhoneAction).kind)
        assertEquals("alarm_snooze", (router.parseIntent("snooze", settings) as CommandIntent.PhoneAction).kind)
        assertEquals("timer_dismiss", (router.parseIntent("cancel the timer", settings) as CommandIntent.PhoneAction).kind)
        assertEquals("clear_notifications", (router.parseIntent("clear my notifications", settings) as CommandIntent.PhoneAction).kind)
        assertEquals("buy milk", (router.parseIntent("save a note buy milk", settings) as CommandIntent.AddNote).content)
        assertEquals("pause", (router.parseIntent("stop music", settings) as CommandIntent.MediaAction).command)
    }

    @Test
    fun parsesSeekAndEdit() {
        assertEquals(10, (router.parseIntent("fast forward", settings) as CommandIntent.MediaSeek).seconds)
        assertEquals(30, (router.parseIntent("forward 30 seconds", settings) as CommandIntent.MediaSeek).seconds)
        assertEquals(-10, (router.parseIntent("rewind", settings) as CommandIntent.MediaSeek).seconds)
        assertEquals(-120, (router.parseIntent("rewind 2 minutes", settings) as CommandIntent.MediaSeek).seconds)
        assertEquals(-15, (router.parseIntent("go back 15 seconds", settings) as CommandIntent.MediaSeek).seconds)
        assertTrue(router.parseIntent("go back", settings) is CommandIntent.NavigateBack)
        assertEquals("select_all", (router.parseIntent("select all", settings) as CommandIntent.EditAction).kind)
        assertEquals("paste", (router.parseIntent("Rakshi, paste", settings) as CommandIntent.EditAction).kind)
    }

    @Test
    fun parsesCallControl() {
        for (c in listOf("end call", "hang up", "end the call", "Rakshi, hang up")) {
            assertEquals(c, "end", (router.parseIntent(c, settings) as CommandIntent.CallControl).kind)
        }
        assertEquals("speaker_on", (router.parseIntent("turn on speaker", settings) as CommandIntent.CallControl).kind)
        assertEquals("speaker_on", (router.parseIntent("speaker on", settings) as CommandIntent.CallControl).kind)
        assertEquals("speaker_off", (router.parseIntent("turn off the speaker", settings) as CommandIntent.CallControl).kind)
        assertEquals("mute", (router.parseIntent("mute call", settings) as CommandIntent.CallControl).kind)
        assertEquals("unmute", (router.parseIntent("unmute my mic", settings) as CommandIntent.CallControl).kind)
        assertTrue(router.parseIntent("mute", settings) is CommandIntent.Device)
    }

    @Test
    fun parsesInCallControls() {
        val p = com.vega.assistant.ai.CallControlParser
        assertEquals("hold", p.parse("hold the call")!!.kind)
        assertEquals("hold", p.parse("hold", inCall = true)!!.kind)
        assertEquals("unhold", p.parse("resume", inCall = true)!!.kind)
        assertEquals("mute", p.parse("mute", inCall = true)!!.kind)
        assertEquals("speaker_on", p.parse("speaker", inCall = true)!!.kind)
        assertEquals("swap", p.parse("swap calls", inCall = true)!!.kind)
        assertEquals("merge", p.parse("merge calls", inCall = true)!!.kind)
        assertEquals("video", p.parse("video call", inCall = true)!!.kind)
        assertEquals("add_call", p.parse("add another call")!!.kind)
        assertEquals("ravi", p.parse("add call to ravi")!!.arg)
        // Outside a call these short words must stay free for other commands.
        assertTrue(p.parse("hold") == null)
        assertTrue(p.parse("speaker") == null)
        assertTrue(p.parse("video call ravi") == null)
    }

    @Test
    fun normalSentencesAreNotCommands() {
        for (c in listOf("close the door", "quit smoking tips", "exit strategy for startups", "kill process in linux",
            "call of duty game", "that is a mute point", "mute the group chat on whatsapp", "can you hear me", "stop the car")) {
            assertTrue(c, router.parseIntent(c, settings) is CommandIntent.AiPrompt)
        }
        assertTrue(router.parseIntent("mute", settings) is CommandIntent.Device)
        assertTrue(router.parseIntent("mute the phone", settings) is CommandIntent.Device)
    }
}

// ---- from InactiveAndDrawAskTest.kt ----
class InactiveAndDrawAskTest {
    @Test fun inactiveWordsPutHerToSleep() {
        for (s in listOf("inactive", "Inactive.", "go inactive", "be inactive please", "inactive mode", "go to inactive mode",
                "deactivate", "stand by", "stop listening", "silent"))
            assertTrue("should sleep: $s", SleepCommandParser.matches(s.lowercase()))
    }

    @Test fun normalSentencesDoNotSleep() {
        for (s in listOf("open youtube", "make the screen inactive", "is the app inactive", "call ravi", "what is active"))
            assertFalse("should not sleep: $s", SleepCommandParser.matches(s))
    }

    @Test fun drawAskTriggers() {
        assertEquals("", DrawAskCommand.parse("circle to search"))
        assertEquals("", DrawAskCommand.parse("draw on screen"))
        assertEquals("", DrawAskCommand.parse("ask anything"))
        assertEquals("", DrawAskCommand.parse("Draw on the screen."))
        assertEquals("tell me what it is", DrawAskCommand.parse("circle this and tell me what it is"))
        assertEquals("what is this", DrawAskCommand.parse("ask about this screen, what is this"))
    }

    @Test fun drawAskDoesNotStealOtherCommands() {
        for (s in listOf("draw a picture of a cat", "what is circle to search", "ask my mom to call", "open youtube", "take a screenshot", "circle of life meaning"))
            assertNull("should not match: $s", DrawAskCommand.parse(s))
    }
}

// ---- from MediaExtrasTest.kt ----
class MediaExtrasTest {
    @Test fun whatsPlaying() {
        assertEquals(MediaExtras.Cmd.NowPlaying, MediaExtras.parse("What's this song?"))
        assertEquals(MediaExtras.Cmd.NowPlaying, MediaExtras.parse("which song is this"))
    }

    @Test fun restart() {
        assertEquals(MediaExtras.Cmd.Restart, MediaExtras.parse("restart the song"))
        assertEquals(MediaExtras.Cmd.Restart, MediaExtras.parse("play it again"))
    }

    @Test fun seekToPosition() {
        assertEquals(MediaExtras.Cmd.SeekTo(90_000L), MediaExtras.parse("go to 1:30"))
        assertEquals(MediaExtras.Cmd.SeekTo(130_000L), MediaExtras.parse("seek to 2 minutes 10 seconds"))
        assertNull(MediaExtras.parse("go to settings"))
    }

    @Test fun sleepTimer() {
        assertEquals(MediaExtras.Cmd.Sleep(20), MediaExtras.parse("set sleep timer 20 minutes"))
        assertEquals(MediaExtras.Cmd.Sleep(60), MediaExtras.parse("sleep timer for 1 hour"))
        assertEquals(MediaExtras.Cmd.Sleep(30), MediaExtras.parse("stop the music in 30 minutes"))
        assertEquals(MediaExtras.Cmd.CancelSleep, MediaExtras.parse("cancel sleep timer"))
    }

    @Test fun otherSentencesAreIgnored() {
        assertNull(MediaExtras.parse("what is the capital of france"))
        assertNull(MediaExtras.parse("next song"))
    }
}

// ---- from PaymentGuardTest.kt ----
class PaymentGuardTest {
    @Test fun paymentAppsAreProtected() {
        assertTrue(PaymentGuard.isPaymentPackage("com.google.android.apps.nbu.paisa.user"))
        assertTrue(PaymentGuard.isPaymentPackage("com.phonepe.app"))
        assertTrue(PaymentGuard.isPaymentPackage("net.one97.paytm"))
        assertTrue(PaymentGuard.isPaymentPackage("in.org.npci.upiapp"))
        assertTrue(PaymentGuard.isPaymentPackage("com.sbi.lotusintouch"))
        assertTrue(PaymentGuard.isPaymentPackage("com.somebank.mobile"))
    }
    @Test fun normalAppsAreNot() {
        assertFalse(PaymentGuard.isPaymentPackage("com.google.android.youtube"))
        assertFalse(PaymentGuard.isPaymentPackage("com.whatsapp"))
        assertFalse(PaymentGuard.isPaymentPackage("com.instagram.android"))
        assertFalse(PaymentGuard.isPaymentPackage(""))
    }
}

// ---- from ScreenAgentTest.kt ----
class ScreenAgentTest {
    @Test fun tasksTrigger() {
        assertTrue(ScreenAgent.looksLikeScreenTask("find a biryani place on swiggy and add it to cart"))
        assertTrue(ScreenAgent.looksLikeScreenTask("agent post this photo on instagram"))
        assertTrue(ScreenAgent.looksLikeScreenTask("download the latest invoice from my email"))
    }
    @Test fun questionsDoNot() {
        assertFalse(ScreenAgent.looksLikeScreenTask("what is the capital of france"))
        assertFalse(ScreenAgent.looksLikeScreenTask("explain how to send an email"))
        assertFalse(ScreenAgent.looksLikeScreenTask("hello there"))
    }
    @Test fun youtubeAndWhatsApp() {
        assertTrue(ScreenAgent.looksLikeScreenTask("subscribe to this channel"))
        assertTrue(ScreenAgent.looksLikeScreenTask("skip the ad"))
        assertTrue(ScreenAgent.looksLikeScreenTask("reply to ravi saying ok on whatsapp"))
        assertTrue(ScreenAgent.looksLikeScreenTask("read my last whatsapp message from amma"))
        assertFalse(ScreenAgent.looksLikeScreenTask("what is youtube"))
    }
}

// ---- from ScreenQuestionTest.kt ----
class ScreenQuestionTest {
    private fun p(s: String) = ScreenQuestionParser.parse(s)

    @Test fun summarizeAndExplain() {
        for (s in listOf("what's on my screen", "What is on the screen", "what am I looking at", "summarize this page", "summarise this", "what does this screen say"))
            assertTrue("summary: $s", p(s)!!.startsWith("Briefly tell the user"))
        assertTrue(p("explain this screen")!!.startsWith("Explain"))
    }

    @Test fun readAndTranslate() {
        assertTrue(p("read my screen")!!.startsWith("Read out"))
        assertTrue(p("read this page out loud")!!.startsWith("Read out"))
        assertTrue(p("translate this screen to telugu")!!.contains("into Telugu"))
        assertTrue(p("translate this page")!!.contains("into English"))
    }

    @Test fun freeQuestions() {
        assertEquals("Using the screen text, answer: who sent the last message", p("on my screen, who sent the last message"))
        assertEquals("Using the screen text, answer: what is the total amount", p("what is the total amount on this screen"))
        assertEquals("Using the screen text, answer: find the delivery date", p("find the delivery date on this page"))
        assertTrue(p("Hey Rakshi, what's on my screen")!!.startsWith("Briefly"))
    }

    @Test fun doesNotStealOtherCommands() {
        for (s in listOf("take a screenshot", "turn off screen", "rotate screen", "read my notifications", "read my shopping list",
                "open youtube", "what is the capital of india", "screen brightness up", "call ravi", "what's the time"))
            assertNull("should not match: $s", p(s))
    }
}

// ---- from SmartCommandsTest.kt ----
class SmartCommandsTest {

    // Friday 11 Dec 2026, 10:00
    private val now = LocalDateTime.of(2026, 12, 11, 10, 0)
    private fun p(s: String) = SmartCommandParser.parse(s, now)

    @Test fun reminderRelative() {
        val r = p("remind me to drink water in 20 minutes") as SmartIntent.Reminder
        assertEquals("drink water", r.task)
        assertEquals(now.plusMinutes(20), r.at)
        val h = p("Remind me to call Ravi in 2 hours") as SmartIntent.Reminder
        assertEquals("call ravi", h.task); assertEquals(now.plusHours(2), h.at)
        val half = p("remind me to check the oven in half an hour") as SmartIntent.Reminder
        assertEquals(now.plusMinutes(30), half.at)
        val word = p("remind me to stretch in ten minutes") as SmartIntent.Reminder
        assertEquals(now.plusMinutes(10), word.at)
    }

    @Test fun reminderClock() {
        val r = p("remind me to call mom at 6 pm") as SmartIntent.Reminder
        assertEquals("call mom", r.task); assertEquals(LocalDateTime.of(2026, 12, 11, 18, 0), r.at)
        val past = p("remind me to pay rent at 9 am") as SmartIntent.Reminder
        assertEquals(LocalDateTime.of(2026, 12, 12, 9, 0), past.at) // 9 am already passed -> tomorrow
        val bare = p("remind me to take medicine at 5") as SmartIntent.Reminder
        assertEquals(LocalDateTime.of(2026, 12, 11, 17, 0), bare.at) // next 5 o'clock is 5 pm
        val tm = p("remind me tomorrow at 7:30 am to go for a walk") as SmartIntent.Reminder
        assertEquals("go for a walk", tm.task); assertEquals(LocalDateTime.of(2026, 12, 12, 7, 30), tm.at)
        val tonight = p("remind me to lock the gate tonight") as SmartIntent.Reminder
        assertEquals("lock the gate", tonight.task); assertEquals(LocalDateTime.of(2026, 12, 11, 21, 0), tonight.at)
        val payFirst = p("remind me to pay 500 to ravi at 5 pm") as SmartIntent.Reminder
        assertEquals("pay 500 to ravi", payFirst.task)
        val dflt = p("remind me to stand up") as SmartIntent.Reminder
        assertEquals(now.plusMinutes(10), dflt.at)
        val setR = p("set a reminder to submit report tomorrow") as SmartIntent.Reminder
        assertEquals("submit report", setR.task); assertEquals(LocalDateTime.of(2026, 12, 12, 9, 0), setR.at)
    }

    @Test fun emi() {
        val e = p("EMI for 5 lakh at 9 percent for 5 years") as SmartIntent.Emi
        assertEquals(500000.0, e.principal, 0.01); assertEquals(9.0, e.annualRatePct, 0.0); assertEquals(60, e.months)
        val m = SmartTools.emi(e.principal, e.annualRatePct, e.months)
        assertEquals(10379.0, m, 1.0) // standard bank value ≈ ₹10,379
        assertTrue(SmartTools.emiReply(e).contains("₹10,379"))
        val k = p("what is the emi on 50k at 12% for 12 months") as SmartIntent.Emi
        assertEquals(50000.0, k.principal, 0.01); assertEquals(12, k.months)
    }

    @Test fun percent() {
        val g = p("18 percent GST on 5000") as SmartIntent.Percent
        assertEquals(PercentMode.ADD, g.mode); assertEquals("GST", g.label)
        assertEquals("18% GST on ₹5,000 is ₹900. Total ₹5,900.", SmartTools.percentReply(g))
        val of = p("what is 15% of 2400") as SmartIntent.Percent
        assertEquals("15% of ₹2,400 is ₹360.", SmartTools.percentReply(of))
        val off = p("20 percent off 1500") as SmartIntent.Percent
        assertEquals(PercentMode.SUBTRACT, off.mode)
        assertTrue(SmartTools.percentReply(off).endsWith("You pay ₹1,200."))
    }

    @Test fun inrFormatting() {
        assertEquals("₹12,34,567.50", SmartTools.inr(1234567.5))
        assertEquals("₹999", SmartTools.inr(999.0))
        assertEquals("₹1,00,000", SmartTools.inr(100000.0))
        assertEquals(10_000_000.0, SmartCommandParser.parseAmount("1 crore")!!, 0.0)
    }

    @Test fun daysUntil() {
        val x = p("how many days until christmas") as SmartIntent.DaysUntil
        assertEquals(LocalDate.of(2026, 12, 25), x.target)
        assertEquals("14 days until Christmas.", SmartTools.daysUntilReply(x, now.toLocalDate()))
        val d = p("days left until 15 august") as SmartIntent.DaysUntil
        assertEquals(LocalDate.of(2027, 8, 15), d.target)
        val ny = p("how many days to new year") as SmartIntent.DaysUntil
        assertEquals(LocalDate.of(2027, 1, 1), ny.target)
    }

    @Test fun listsNavSms() {
        assertEquals(SmartIntent.ReadList("shopping"), p("read my shopping list"))
        assertEquals(SmartIntent.ReadList("shopping"), p("what's on my shopping list"))
        assertEquals(SmartIntent.ReadList("reminder"), p("what are my reminders"))
        assertEquals(SmartIntent.ClearList("shopping"), p("clear my shopping list"))
        assertEquals(SmartIntent.Navigate("hanamkonda bus stand", "d"), p("navigate to Hanamkonda bus stand"))
        assertEquals(SmartIntent.Navigate("charminar", "w"), p("directions to charminar by walk"))
        assertEquals(SmartIntent.Navigate("kazipet station", "l"), p("take me to kazipet station on bike"))
        assertEquals(SmartIntent.SendSms("ravi", "I'm on my way"), p("text Ravi saying I'm on my way"))
        assertEquals(SmartIntent.SendSms("mom", "Reached"), p("send sms to mom saying reached"))
    }

    @Test fun modesAndMisc() {
        assertEquals(SmartIntent.RingerMode("dnd_on"), p("turn on do not disturb"))
        assertEquals(SmartIntent.RingerMode("dnd_off"), p("do not disturb off"))
        assertEquals(SmartIntent.RingerMode("silent"), p("silent mode"))
        assertEquals(SmartIntent.RingerMode("vibrate"), p("put phone on vibrate"))
        assertEquals(SmartIntent.RingerMode("normal"), p("ring mode"))
        assertEquals(SmartIntent.ReadNotifications, p("read my notifications"))
        assertEquals(SmartIntent.ReadNotifications, p("who messaged me"))
        assertEquals(SmartIntent.RepeatLast, p("say that again"))
        assertEquals(SmartIntent.SpeechSpeed("slower"), p("speak slower"))
        assertEquals(SmartIntent.SpeechSpeed("faster"), p("talk faster"))
        assertEquals(SmartIntent.Routine("morning"), p("start my day"))
        assertEquals(SmartIntent.Routine("night"), p("good night"))
        assertEquals(SmartIntent.Help, p("what can you do"))
        assertEquals(SmartIntent.Help, p("Hey Rakshi, what can you do?"))
    }

    @Test fun doesNotStealOtherCommands() {
        for (s in listOf("call ravi", "open youtube", "play believer", "pay 250 to ravi on phonepe", "volume up",
                "set timer for 5 minutes", "whatsapp ravi saying hi", "take a note buy milk", "what is the capital of india",
                "flashlight on", "show notifications", "type hello", "go home", "send")) {
            assertNull("should not match: $s", p(s))
        }
    }

    @Test fun spokenTimes() {
        assertEquals("in 20 minutes", SmartTools.whenSpoken(now.plusMinutes(20), now))
        assertEquals("at 6:00 PM today", SmartTools.whenSpoken(LocalDateTime.of(2026, 12, 11, 18, 0), now))
        assertEquals("at 7:30 AM tomorrow", SmartTools.whenSpoken(LocalDateTime.of(2026, 12, 12, 7, 30), now))
        assertEquals(0.89f, SmartTools.nextSpeechRate(1.04f, "slower"), 0.001f)
    }
}

// ---- from WakeFuzzyTest.kt ----
class WakeFuzzyTest {
    @Test fun mispronouncedNamesWake() {
        for (n in listOf("rakshi", "rakhi", "raakshi", "rakshee", "raksi", "rak shi", "hey rakhi", "ok raakshi")) {
            assertEquals("failed for $n", "", WakeFuzzy.matchLeadingName(n, "Rakshi"))
        }
    }
    @Test fun commandAfterNameIsKept() {
        assertEquals("open youtube", WakeFuzzy.matchLeadingName("hey rakhi open youtube", "Rakshi"))
    }
    @Test fun ordinaryWordsDoNotWake() {
        for (n in listOf("open youtube", "make a call", "rocks", "racks please", "rugs", "music please", "next song")) {
            assertNull("false wake for $n", WakeFuzzy.matchLeadingName(n, "Rakshi"))
        }
    }
}

// ---- Vega wake word + playback commands ----
class VegaWakeTest {
    private val router = AiEngineRouter()
    private val settings = VegaSettings(assistantName = "Vega")

    @Test
    fun allFourWakeFormsWork() {
        for (p in listOf("Vega", "Hey Vega", "Hi Vega", "Ok Vega", "okay vega", "hay vega", "hi veega")) {
            assertTrue(p, router.matchWakePhrase(p, settings) is WakeMatchResult.WakeOnly)
        }
    }

    @Test
    fun wakeWithCommand() {
        val r = router.matchWakePhrase("Hey Vega next song", settings)
        assertTrue(r is WakeMatchResult.WakeWithCommand)
        assertEquals("next song", (r as WakeMatchResult.WakeWithCommand).command)
    }

    @Test
    fun vegasIsNotTheName() {
        assertNull(WakeFuzzy.matchLeadingName("las vegas trip", "Vega"))
        assertNull(WakeFuzzy.matchLeadingName("vegas is nice", "Vega"))
    }

    @Test
    fun playbackCommandsAreNeverScreenTasks() {
        for (c in listOf("next song", "previous song", "pause", "pause the music", "resume", "resume video", "play music", "stop music")) {
            assertFalse(c, ScreenAgent.looksLikeScreenTask(c))
        }
    }

    @Test
    fun mediaCommandsParseWithVegaPrefix() {
        for (c in listOf("hey vega pause the music", "vega next song", "ok vega previous song", "hi vega resume")) {
            assertTrue(c, router.parseIntent(c, settings) is CommandIntent.MediaAction)
        }
    }
}

// ---- voiceprint profile store + learning guards (pure logic, no microphone, no model) ----
class OwnerVoiceprintProfileTest {
    private val eng = com.vega.assistant.voice.OwnerVoiceprintEngine

    /** A unit vector pointing mostly along axis [main], with a little of axis [side] mixed in. */
    private fun vec(main: Int, side: Int = (main + 1) % 8, mix: Float = 0f): FloatArray {
        val v = FloatArray(8)
        v[main] = 1f
        v[side] += mix
        val n = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(8) { v[it] / n }
    }

    private fun enrolled(): String = eng.encodeProfiles(
        listOf(
            com.vega.assistant.voice.OwnerVoiceprintEngine.Profile('E', vec(0, 1, 0.10f)),
            com.vega.assistant.voice.OwnerVoiceprintEngine.Profile('E', vec(0, 2, 0.15f)),
            com.vega.assistant.voice.OwnerVoiceprintEngine.Profile('S', vec(0, 3, 0.12f)),
            com.vega.assistant.voice.OwnerVoiceprintEngine.Profile('E', vec(0, 4, 0.08f))
        )
    )

    @Test
    fun oldUntaggedProfilesStillLoadAsEnrolled() {
        val legacy = eng.serialize(vec(0)) + ";" + eng.serialize(vec(0, 1, 0.1f))
        val list = eng.parseProfiles(legacy)
        assertEquals(2, list.size)
        assertTrue(list.all { it.kind == 'E' })
    }

    @Test
    fun encodeAndParseRoundTrip() {
        val s = enrolled()
        val back = eng.parseProfiles(s)
        assertEquals(4, back.size)
        assertEquals(listOf('E', 'E', 'S', 'E'), back.map { it.kind })
    }

    @Test
    fun learnsAVoiceCloseToTheEnrolledOne() {
        val next = eng.addLearnedProfile(enrolled(), vec(0, 5, 0.2f))
        assertEquals(1, eng.learnedCount(next))
        assertEquals(4, eng.parseProfiles(next).count { it.kind != 'L' })
    }

    @Test
    fun refusesAVoiceFarFromTheEnrolledOne() {
        val s = enrolled()
        assertEquals(s, eng.addLearnedProfile(s, vec(5)))   // orthogonal = someone else: profile must not drift
    }

    @Test
    fun refusesNearDuplicates() {
        val once = eng.addLearnedProfile(enrolled(), vec(0, 5, 0.2f))
        assertEquals(once, eng.addLearnedProfile(once, vec(0, 5, 0.2f)))
    }

    @Test
    fun learnedPoolIsCappedAndEnrolledSamplesAreNeverDropped() {
        var s = enrolled()
        for (i in 0 until 40) s = eng.addLearnedProfile(s, vec(0, 1 + i % 7, 0.12f + 0.02f * i), maxLearned = 5)
        assertTrue(eng.learnedCount(s) <= 5)
        assertEquals(4, eng.parseProfiles(s).count { it.kind != 'L' })
    }

    @Test
    fun scoreUsesTheClosestSamples() {
        val s = enrolled()
        assertTrue(eng.score(s, vec(0, 1, 0.1f)) > 0.9f)
        assertTrue(eng.score(s, vec(6)) < 0.2f)
    }

    @Test
    fun thresholdIsLowerForShortPhrasesAndNoise() {
        assertTrue(eng.threshold(0.5f, false) < eng.threshold(1.5f, false))
        assertTrue(eng.threshold(1.5f, true) < eng.threshold(1.5f, false))
        assertTrue(eng.threshold(0.3f, true, -0.04f) >= 0.34f)
    }
}

// ---- playback words: next / previous / pause (also "pass") / resume / continue ----
class PlaybackWordsTest {
    private fun cmd(s: String) = com.vega.assistant.ai.MediaCommandParser.parse(s)?.command

    @Test
    fun pauseAndItsMishearings() {
        for (c in listOf("pause", "pause the music", "stop music", "pass", "pass the music", "paws", "hey vega pass")) assertEquals(c, "pause", cmd(c))
        assertNull(cmd("pass the salt"))
    }

    @Test
    fun resumeAndContinue() {
        for (c in listOf("resume", "resume the music", "continue", "continue playing", "continue the music", "carry on", "unpause", "hey vega continue"))
            assertEquals(c, "play", cmd(c))
        assertNull(cmd("continue reading my messages"))
    }

    @Test
    fun nextAndPreviousIncludingMishearings() {
        for (c in listOf("next", "next song", "skip", "play next", "nest song", "necks song")) assertEquals(c, "next", cmd(c))
        for (c in listOf("previous", "previous song", "prev", "previews", "previews song", "go back one song", "last song")) assertEquals(c, "previous", cmd(c))
    }

    @Test
    fun fastPathAndInstantDelays() {
        assertTrue(com.vega.assistant.ai.FastMedia.parse("nest song") != null)
        assertEquals(350L, com.vega.assistant.ai.FastMedia.instantDelay("pass", mediaActive = true))
        assertNull(com.vega.assistant.ai.FastMedia.instantDelay("pass", mediaActive = false))
        assertEquals(600L, com.vega.assistant.ai.FastMedia.instantDelay("continue", mediaActive = true))
    }
}

// ---- companion check-ins (wake-up, meals, good night)
class CompanionCheckInTest {
    private val zone = java.time.ZoneId.of("Asia/Kolkata")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = java.time.ZonedDateTime.of(y, m, d, h, min, 0, 0, zone)
    private val wake = com.vega.assistant.service.CheckInSlot.WAKE
    private val dinner = com.vega.assistant.service.CheckInSlot.DINNER
    private val night = com.vega.assistant.service.CheckInSlot.NIGHT
    private val ci = com.vega.assistant.service.CompanionCheckIn

    @Test fun timesAreShownInTwelveHourClock() {
        assertEquals("5:30 am", ci.format(330))
        assertEquals("12:00 am", ci.format(0))
        assertEquals("12:00 pm", ci.format(720))
        assertEquals("1:00 pm", ci.format(780))
        assertEquals("10:00 pm", ci.format(1320))
    }

    @Test fun wakeUpAlreadyPassedTodayIsArmedForTomorrow() {
        val now = at(2026, 12, 18, 6, 0)
        assertEquals(at(2026, 12, 19, 5, 30).toInstant().toEpochMilli(), ci.nextTriggerFor(wake, now))
    }

    @Test fun dinnerLaterTodayIsArmedForToday() {
        val now = at(2026, 12, 18, 19, 0)
        assertEquals(at(2026, 12, 18, 20, 0).toInstant().toEpochMilli(), ci.nextTriggerFor(dinner, now))
    }

    @Test fun anAlarmExactlyNowIsNotRepeatedImmediately() {
        val now = at(2026, 12, 18, 22, 0)
        assertEquals(at(2026, 12, 19, 22, 0).toInstant().toEpochMilli(), ci.nextTriggerFor(night, now))
    }

    @Test fun slotsAreInDayOrderAndUnique() {
        val all = com.vega.assistant.service.CheckInSlot.entries
        val minutes = all.map { it.hour * 60 + it.minute }
        assertEquals(minutes.sorted(), minutes)
        assertEquals(all.size, all.map { it.code }.toSet().size)
        assertEquals(all.size, all.map { it.key }.toSet().size)
    }

    @Test fun snoozeWordsAreRecognisedAndNormalAnswersAreNot() {
        assertTrue(ci.isSnooze("later"))
        assertTrue(ci.isSnooze("10 more minutes please"))
        assertTrue(ci.isSnooze("not now"))
        assertTrue(ci.isSnooze("కాసేపు తరువాత"))
        assertTrue(ci.isSnooze("थोड़ी देर बाद"))
        assertFalse(ci.isSnooze("I had idli for breakfast"))
        assertFalse(ci.isSnooze("yes I am awake"))
    }
}
