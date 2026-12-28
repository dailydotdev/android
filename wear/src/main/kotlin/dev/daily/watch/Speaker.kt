package dev.daily.watch

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.daily.shared.SpokenText
import dev.daily.shared.WatchBrief
import dev.daily.shared.WatchPost
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

// Reads posts, headlines and briefings out loud. On the main thread only.
class Speaker(private val context: Context) {
    data class Item(val title: String, val text: String)

    var isPlaying by mutableStateOf(false)
        private set
    var playlistId by mutableStateOf<String?>(null)
        private set
    var items by mutableStateOf(emptyList<Item>())
        private set
    var index by mutableIntStateOf(0)
        private set

    val current get() = items.getOrNull(index)
    val hasNext get() = index + 1 < items.size

    // Under the title, wherever the player is shown.
    val position: String
        get() = if (items.size > 1) {
            context.getString(R.string.position, index + 1, items.size)
        } else {
            context.getString(R.string.app_name)
        }

    // What the system's own controls see.
    val player by lazy { SpeechPlayer(context, this) }

    private val nowhere = File("/dev/null")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "daily:listen").apply { setReferenceCounted(false) }

    private var engine: CompletableDeferred<TextToSpeech?>? = null
    private var starting: Job? = null
    private var service: ListenableFuture<MediaController>? = null

    // What is heard, from a start until the next. Paused or not.
    @Volatile
    private var output: SpeechOutput? = null
    private var runs = 0

    // The last item the engine has been given.
    private var queued = -1
    private var isInterrupted = false
    private var waitingSince = 0L

    // True when there is something to show a player for: a list that plays.
    fun play(items: List<Item>, id: String): Boolean {
        if (items.isEmpty()) {
            return false
        }
        // The same list goes on where it was. One that has changed since it
        // was paused starts afresh.
        if (playlistId == id && (isPlaying || this.items == items)) {
            if (!isPlaying) toggle()
        } else {
            stop()
            this.items = items
            playlistId = id
            start(0)
        }
        return items.size > 1 && isPlaying
    }

    fun toggle() {
        isInterrupted = false
        when {
            current == null -> Unit
            isPlaying -> {
                pause()
                audio.abandonAudioFocusRequest(focus)
            }
            output == null -> start(index)
            canPlay() -> {
                output?.resume()
                markPlaying(true)
            }
        }
    }

    fun move(step: Int) = jump(index + step)

    fun jump(to: Int) {
        if (to in items.indices) start(to)
    }

    fun stop() {
        close()
        audio.abandonAudioFocusRequest(focus)
        engine?.let { pending -> scope.launch { pending.await()?.shutdown() } }
        engine = null
        items = emptyList()
        index = 0
        playlistId = null
        isInterrupted = false
        waitingSince = 0
        player.refresh()
        service?.let {
            MediaController.releaseFuture(it)
            context.stopService(Intent(context, ListenService::class.java))
        }
        service = null
    }

    // For a sign-out: everything but the headlines may be the member's own.
    fun stopPersonal() {
        if (playlistId != null && playlistId != HEADLINES) stop()
    }

    private fun pause() {
        output?.pause()
        markPlaying(false)
    }

    private fun markPlaying(value: Boolean) {
        if (value != isPlaying) {
            if (value) {
                ContextCompat.registerReceiver(
                    context,
                    noisy,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            } else {
                context.unregisterReceiver(noisy)
            }
            isPlaying = value
        }
        if (value) wakeLock.acquire(WAKE_LOCK_MS) else if (wakeLock.isHeld) wakeLock.release()
        player.refresh()
    }

    // Lets go of what is playing, to start anew or not at all.
    private fun close() {
        starting?.cancel()
        output?.close()
        output = null
        engine?.takeIf { it.isCompleted }?.let { ready -> scope.launch { ready.await()?.stop() } }
        if (isPlaying) markPlaying(false)
    }

    // Asks for headphones when there is nothing to play on.
    private fun canPlay(): Boolean {
        if (hasOutput()) {
            waitingSince = 0
            return audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        waitingSince = SystemClock.elapsedRealtime()
        askForHeadphones()
        return false
    }

    private fun start(position: Int) {
        close()
        index = position
        if (!canPlay()) {
            player.refresh()
            return
        }
        val output = SpeechOutput(++runs, scope, speech, ::heard, ::stop)
        this.output = output
        markPlaying(true)
        connect()
        starting = scope.launch {
            val voice = engine()
            if (voice == null) {
                Toast.makeText(context, R.string.cannot_listen, Toast.LENGTH_LONG).show()
                stop()
                return@launch
            }
            speak(voice, position, output)
        }
    }

    // One item ahead of what is heard, as a gap is where the watch may doze off.
    private fun heard(position: Int) {
        val output = output ?: return
        index = position
        player.refresh()
        if (isPlaying) wakeLock.acquire(WAKE_LOCK_MS)
        if (queued == position && hasNext) {
            starting = scope.launch { engine()?.let { speak(it, position + 1, output) } }
        }
    }

    // A session's service, which keeps the app running with the wrist down for
    // as long as the player plays.
    private fun connect() {
        // The system can take a service away, and then this is no longer one.
        val isConnected = service?.let { !it.isDone || runCatching { it.get().isConnected }.getOrDefault(false) }
        if (isConnected == true) {
            return
        }
        val token = SessionToken(context, ComponentName(context, ListenService::class.java))
        service = MediaController.Builder(context, token).buildAsync()
    }

    // The engine

    private suspend fun engine(): TextToSpeech? {
        engine?.let { return it.await() }
        val pending = CompletableDeferred<TextToSpeech?>()
        engine = pending
        var voice: TextToSpeech? = null
        voice = TextToSpeech(context) { status ->
            // Without an engine this comes before there is a voice.
            scope.launch {
                voice?.setOnUtteranceProgressListener(progress)
                if (status != TextToSpeech.SUCCESS) voice?.shutdown()
                pending.complete(voice.takeIf { status == TextToSpeech.SUCCESS })
            }
        }
        return pending.await()
    }

    private suspend fun speak(voice: TextToSpeech, position: Int, output: SpeechOutput) {
        val text = items[position].text
        queued = position
        val language = foreignLanguage(voice, text)
        if (language != null) voice.language = language else voice.defaultVoice?.let { voice.voice = it }
        val parts = SpokenText.parts(text, TextToSpeech.getMaxSpeechInputLength())
        parts.forEachIndexed { number, part ->
            val end = when {
                number < parts.lastIndex -> End.PART
                position < items.lastIndex -> End.ITEM
                else -> End.LIST
            }
            // The sound comes to `progress`. The engine wants a file as well.
            val id = Utterance(output.run, position, end).toString()
            val answer = voice.synthesizeToFile(text.substring(part), Bundle(), nowhere, id)
            // It never hears of one it does not take.
            if (answer != TextToSpeech.SUCCESS) progress.onDone(id)
        }
    }

    // The language of a text the watch's own voice would read wrong, if there
    // is a voice for it.
    private suspend fun foreignLanguage(voice: TextToSpeech, text: String): Locale? {
        val own = voice.defaultVoice?.locale ?: Locale.getDefault()
        val spoken = withContext(Dispatchers.Default) {
            val result = context.getSystemService(TextClassificationManager::class.java)?.textClassifier
                ?.detectLanguage(TextLanguage.Request.Builder(text).build())
            // Not every watch can tell, and nearly every post is in English.
            result?.takeIf { it.localeHypothesisCount > 0 }?.getLocale(0)
                ?.takeIf { result.getConfidenceScore(it) > SURE }?.language ?: "en"
        }
        val locale = if (spoken == "en") Locale.US else Locale.forLanguageTag(spoken)
        return locale.takeIf {
            own.language != spoken && voice.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE
        }
    }

    private enum class End { PART, ITEM, LIST }

    private data class Utterance(val run: Int, val position: Int, val end: End) {
        override fun toString() = "$run $position $end"

        companion object {
            fun of(id: String): Utterance? = id.split(' ').takeIf { it.size == 3 }
                ?.let { Utterance(it[0].toInt(), it[1].toInt(), End.valueOf(it[2])) }
        }
    }

    // On a thread of the engine's own.
    private val progress = object : UtteranceProgressListener() {
        override fun onBeginSynthesis(id: String, rate: Int, format: Int, channels: Int) =
            current(id) { begin(rate, format, channels) }

        override fun onAudioAvailable(id: String, bytes: ByteArray) = current(id) { add(it.position, bytes) }

        override fun onStart(id: String) = Unit

        override fun onDone(id: String) = current(id) {
            if (it.end != End.PART) endItem(it.position, isLast = it.end == End.LIST)
        }

        @Deprecated("Asked for by the class")
        override fun onError(id: String) = onDone(id)

        override fun onError(id: String, code: Int) {
            Log.w(TAG, "The engine failed with $code")
            onDone(id)
        }

        private fun current(id: String, work: SpeechOutput.(Utterance) -> Unit) {
            val utterance = Utterance.of(id) ?: return
            output?.takeIf { it.run == utterance.run }?.work(utterance)
        }
    }

    // The watch's audio

    private val speech = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(speech)
        // Words that are only turned down are lost.
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    isInterrupted = false
                    if (isPlaying) pause()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                    if (isPlaying) {
                        pause()
                        isInterrupted = true
                    }
                AudioManager.AUDIOFOCUS_GAIN -> if (isInterrupted) toggle()
            }
        }
        .build()

    // Headphones that go away must not leave it talking out loud.
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (isPlaying) pause()
        }
    }

    private fun hasOutput(): Boolean = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in outputs }

    private val outputs = buildSet {
        // Some watches name a speaker they do not have.
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUDIO_OUTPUT)) {
            add(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        }
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        add(AudioDeviceInfo.TYPE_HEARING_AID)
        add(AudioDeviceInfo.TYPE_USB_HEADSET)
        add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(AudioDeviceInfo.TYPE_BLE_HEADSET)
            add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }
    }

    // The system's Bluetooth settings, which close once headphones connect:
    // https://developer.android.com/training/wearables/overlays/audio
    @SuppressLint("WearRecents")
    private fun askForHeadphones() {
        val settings = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("EXTRA_CONNECTION_ONLY", true)
            .putExtra("EXTRA_CLOSE_ON_CONNECT", true)
            .putExtra("android.bluetooth.devicepicker.extra.FILTER_TYPE", 1)
        try {
            context.startActivity(settings)
        } catch (error: ActivityNotFoundException) {
            Log.w(TAG, "No Bluetooth settings", error)
        }
    }

    // Not for long, or it would start to talk out of nowhere.
    private val isWaiting
        get() = waitingSince > 0 && SystemClock.elapsedRealtime() - waitingSince < WAIT_MS

    // The app is on screen again, maybe with the headphones it asked for.
    fun resume() {
        if (!isWaiting) {
            return
        }
        if (hasOutput()) {
            toggle()
        } else {
            audio.registerAudioDeviceCallback(added, null)
        }
    }

    // Only while the app is on screen: from the background it may not start.
    fun leave() = audio.unregisterAudioDeviceCallback(added)

    private val added = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(devices: Array<out AudioDeviceInfo>) {
            if (isWaiting && hasOutput()) toggle()
        }
    }

    companion object {
        const val HEADLINES = "headlines"
        const val FEED = "feed"
        private const val TAG = "DailySpeaker"
        private const val SURE = 0.7f

        private const val WAIT_MS = 2 * 60 * 1000L

        // Longer than any item. Taken again with each.
        private const val WAKE_LOCK_MS = 10 * 60 * 1000L
    }
}

val WatchPost.spoken get() = Speaker.Item(title, if (summary.isEmpty()) title else "$title. $summary")

val WatchBrief.spoken get() = passages.map { Speaker.Item(title, it) }
