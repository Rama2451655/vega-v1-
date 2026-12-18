package com.vega.assistant.voice

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.vega.assistant.service.NexaMediaNotificationListener

/**
 * v17 media extras (all work offline, no network):
 *  - "what's playing" / "which song is this"
 *  - "restart song" / "play it again"
 *  - "go to 1:30" / "seek to 2 minutes 10 seconds"
 *  - "sleep timer 20 minutes" / "stop the music in 30 minutes" / "cancel sleep timer"
 *  - "are my earbuds connected"
 */
object MediaExtras {
    sealed class Cmd {
        object NowPlaying : Cmd()
        object Restart : Cmd()
        data class SeekTo(val ms: Long) : Cmd()
        data class Sleep(val minutes: Int) : Cmd()
        object CancelSleep : Cmd()
        object Earbuds : Cmd()
    }

    /** [speak] false = just do it (a soft blip), true = the answer is the point, so say it. */
    data class Result(val text: String, val speak: Boolean)

    private val NOW = Regex(
        """^(?:whats|what is)(?: this)? (?:song|track|music)(?: is this| is playing| is it)?$|""" +
            """^(?:whats|what is) playing(?: now| right now)?$|""" +
            """^which (?:song|track) is (?:this|playing)$|^song name$|^name of (?:this|the) (?:song|track)$|""" +
            """^what am i listening to$"""
    )
    private val RESTART = Regex(
        """^(?:restart|replay|start over|play from (?:the )?(?:start|beginning))(?: (?:this|the|that|it))?(?: (?:song|track|video|music))?$|""" +
            """^play (?:this|the|that|it)(?: (?:song|track|video))? again$"""
    )
    private val SEEK_COLON = Regex("""^(?:seek|go|jump|skip|move) to (\d{1,3}):(\d{2})$""")
    private val SEEK_WORDS = Regex(
        """^(?:seek|go|jump|skip|move) to (?:(\d{1,3}) (?:minutes?|mins?))?(?: ?(?:and )?(\d{1,3}) (?:seconds?|secs?))?$"""
    )
    private val SLEEP_A = Regex("""^(?:set (?:a )?)?sleep timer(?: (?:for|of))? (\d{1,3}) (minutes?|mins?|hours?)$""")
    private val SLEEP_B = Regex("""^(?:stop|pause) (?:the )?(?:music|song|video|playing|playback) (?:in|after) (\d{1,3}) (minutes?|mins?|hours?)$""")
    private val CANCEL_SLEEP = Regex("""^(?:cancel|stop|turn off|remove) (?:the |my )?sleep timer$""")
    private val EARBUDS = Regex(
        """^are my (?:earbuds|headphones|earphones|airpods|bluetooth(?: headset)?) connected$|""" +
            """^which (?:earbuds|headphones|bluetooth)(?: device)? (?:is|are) connected$|""" +
            """^(?:earbuds|headphones|bluetooth) status$"""
    )

    private fun normalise(raw: String): String = raw.lowercase()
        .replace("'", "").replace("\u2019", "")
        .replace(Regex("""[.,!?]+"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    /** Pure text -> command, so it can be unit-tested without Android. */
    fun parse(raw: String): Cmd? {
        val t = normalise(raw)
        if (t.isEmpty() || t.length > 60) return null
        if (NOW.matches(t)) return Cmd.NowPlaying
        if (RESTART.matches(t)) return Cmd.Restart
        SEEK_COLON.matchEntire(t)?.let {
            val sec = it.groupValues[2].toInt()
            if (sec < 60) return Cmd.SeekTo((it.groupValues[1].toLong() * 60L + sec) * 1000L)
        }
        SEEK_WORDS.matchEntire(t)?.let {
            val m = it.groupValues[1].toLongOrNull()
            val s = it.groupValues[2].toLongOrNull()
            if (m != null || s != null) return Cmd.SeekTo(((m ?: 0L) * 60L + (s ?: 0L)) * 1000L)
        }
        (SLEEP_A.matchEntire(t) ?: SLEEP_B.matchEntire(t))?.let {
            val n = it.groupValues[1].toInt()
            val minutes = if (it.groupValues[2].startsWith("hour")) n * 60 else n
            if (minutes in 1..600) return Cmd.Sleep(minutes)
        }
        if (CANCEL_SLEEP.matches(t)) return Cmd.CancelSleep
        if (EARBUDS.matches(t)) return Cmd.Earbuds
        return null
    }

    private val main = Handler(Looper.getMainLooper())
    private var sleepTask: Runnable? = null

    private fun cancelSleep(): Boolean {
        val had = sleepTask != null
        sleepTask?.let { main.removeCallbacks(it) }
        sleepTask = null
        return had
    }

    private fun connectedAudioNames(context: Context): List<String> = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == 26 // TYPE_BLE_HEADSET (API 31)
            }
            .map { it.productName?.toString()?.trim().orEmpty().ifBlank { "your earbuds" } }
            .distinct()
    }.getOrDefault(emptyList())

    /** Runs the command and returns what to say, or null when [raw] is not one of these commands. */
    fun handle(context: Context, raw: String): Result? {
        val cmd = parse(raw) ?: return null
        val app = context.applicationContext
        return when (cmd) {
            is Cmd.NowPlaying -> {
                val np = NexaMediaNotificationListener.nowPlaying(app)
                when {
                    np != null -> Result("Playing $np.", true)
                    !NexaMediaNotificationListener.isNotificationAccessEnabled(app) ->
                        Result("Please turn on Notification Access so I can see what is playing.", true)
                    else -> Result("I can't see a song playing right now.", true)
                }
            }
            is Cmd.Restart ->
                if (NexaMediaNotificationListener.seekToAbsolute(app, 0L)) Result("Restarted.", false)
                else Result("I couldn't restart it. Nothing seekable is playing.", true)
            is Cmd.SeekTo ->
                if (NexaMediaNotificationListener.seekToAbsolute(app, cmd.ms)) Result("Jumped.", false)
                else Result("I couldn't jump there. Nothing seekable is playing.", true)
            is Cmd.Sleep -> {
                cancelSleep()
                val task = Runnable {
                    sleepTask = null
                    NexaMediaNotificationListener.pausedByNexa = false
                    runCatching { NexaMediaNotificationListener.dispatchMediaAction(app, "pause") }
                }
                sleepTask = task
                main.postDelayed(task, cmd.minutes * 60_000L)
                Result("Sleep timer set. Music will stop in ${cmd.minutes} minute${if (cmd.minutes == 1) "" else "s"}.", false)
            }
            is Cmd.CancelSleep ->
                if (cancelSleep()) Result("Sleep timer cancelled.", false) else Result("There is no sleep timer running.", true)
            is Cmd.Earbuds -> {
                val names = connectedAudioNames(app)
                if (names.isEmpty()) Result("No earbuds or headphones are connected. Sound is coming from the phone.", true)
                else Result("Connected: ${names.joinToString(", ")}.", true)
            }
        }
    }
}
