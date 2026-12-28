package dev.daily

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.BaseMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.wav.WavExtractor
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.File
import java.util.UUID

// The player behind the lock screen, the notification and headphones. It
// outlives its service, which Android stops when a pause is long: the page can
// still go on from there.
@OptIn(UnstableApi::class)
class BriefSession(private val context: Context) : BriefAudio {
    override var listener: BriefAudio.Listener? = null

    var session: MediaSession? = null
        private set
    private var player: ExoPlayer? = null
    private var metadata = MediaMetadata.EMPTY
    private var isHosted = false
    private var hasFailed = false
    private val main = Handler(Looper.getMainLooper())

    // Only what a passage needs, so that the rest of the library is left out
    // of the app.
    private val sources = ProgressiveMediaSource.Factory(
        FileDataSource.Factory(),
        ExtractorsFactory { arrayOf(WavExtractor()) },
    )
    private val renderers = RenderersFactory { handler, _, audio, _, _ ->
        arrayOf<Renderer>(
            MediaCodecAudioRenderer(context, MediaCodecSelector.DEFAULT, handler, audio),
        )
    }

    override val isPlaying: Boolean
        get() = player?.run {
            playWhenReady &&
                playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                (playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_READY)
        } == true

    // Also during a phone call, after which it goes on.
    val isMeantToPlay: Boolean get() = player?.playWhenReady == true

    private val events = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (isOver) {
                // Not from in here: closing takes away what is still calling us.
                main.removeCallbacks(end)
                main.post(end)
            } else {
                listener?.onChanged()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady && !host()) pause()
        }

        override fun onPlayerError(error: PlaybackException) {
            // The player itself may have forgotten by the time of `end`.
            hasFailed = true
        }

    }

    // Idle is a failure, a stop from outside, or the notification swiped away.
    private val isOver: Boolean
        get() = player?.playbackState.let { it == Player.STATE_ENDED || it == Player.STATE_IDLE }

    private val end = Runnable {
        when {
            // Another brief came first.
            !isOver -> Unit
            hasFailed -> listener?.onFailed()
            else -> listener?.onEnded()
        }
    }

    override fun open(brief: BriefPlayer.Brief): Boolean {
        if (!host()) {
            return false
        }
        metadata = MediaMetadata.Builder()
            .setTitle(brief.title)
            .setArtist(context.getString(R.string.app_name))
            .setArtworkUri(
                Uri.Builder().scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
                    .authority(context.packageName).path(R.mipmap.ic_maskable.toString()).build(),
            )
            .build()
        val page = Links.pending(context, Links.post(brief.id), CAMPAIGN)
        val player = player ?: createPlayer().also { player = it }
        val session = session
        if (session == null) {
            this.session = MediaSession.Builder(context, player)
                // The last one may still be on its way out.
                .setId(UUID.randomUUID().toString())
                .setSessionActivity(page)
                .build()
        } else {
            session.setSessionActivity(page)
        }
        hasFailed = false
        player.setMediaSource(WaitingSource(itemOf(null)))
        player.prepare()
        player.play()
        return true
    }

    private fun createPlayer() = ExoPlayer.Builder(context, renderers, sources)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        // An engine that went away never says so.
        .setStuckBufferingDetectionTimeoutMs(WAIT_LIMIT_MS)
        .build()
        .apply { addListener(events) }

    override fun add(passage: File) {
        val player = player ?: return
        val end = player.mediaItemCount - 1
        val isWaiting = player.currentMediaItemIndex == end
        player.addMediaSource(end, sources.createMediaSource(itemOf(passage)))
        if (isWaiting) {
            player.seekToDefaultPosition(end)
        }
    }

    override fun complete() {
        player?.run { removeMediaItem(mediaItemCount - 1) }
    }

    override fun play() {
        player?.play()
    }

    override fun pause() {
        player?.pause()
    }

    override fun close() {
        session?.release()
        session = null
        player?.run {
            removeListener(events)
            release()
        }
        player = null
        isHosted = false
        context.stopService(service)
    }

    private fun itemOf(passage: File?) = MediaItem.Builder()
        .setUri(passage?.toUri())
        .setMediaMetadata(metadata)
        .build()

    private val service get() = Intent(context, BriefService::class.java)

    // The service takes itself to the foreground once it plays. In the
    // background Android allows neither.
    private fun host(): Boolean = try {
        if (!isHosted) context.startService(service)
        true
    } catch (_: IllegalStateException) {
        false
    }

    fun onServiceStarted() {
        isHosted = true
    }

    fun onServiceGone() {
        isHosted = false
        when {
            session == null -> removeNotification(context)
            isMeantToPlay && !host() -> pause()
        }
    }

    // Stands at the end of the playlist until all passages are there, and never
    // gets ready: the player waits rather than end.
    private class WaitingSource(private val item: MediaItem) : BaseMediaSource() {
        override fun getMediaItem() = item
        override fun prepareSourceInternal(listener: TransferListener?) = Unit
        override fun maybeThrowSourceInfoRefreshError() = Unit
        override fun createPeriod(id: MediaPeriodId, allocator: Allocator, startUs: Long): MediaPeriod =
            error("Never ready")
        override fun releasePeriod(period: MediaPeriod) = Unit
        override fun releaseSourceInternal() = Unit
    }

    companion object {
        private const val CAMPAIGN = "brief_audio"
        private const val WAIT_LIMIT_MS = 60_000

        // One left behind by a paused brief has buttons that do nothing.
        fun removeNotification(context: Context) = NotificationManagerCompat.from(context)
            .cancel(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
    }
}

// Keeps the app alive while a brief plays, with the notification that takes.
@OptIn(UnstableApi::class)
class BriefService : MediaSessionService() {
    private val app get() = application as DailyApplication

    override fun onCreate() {
        super.onCreate()
        val notifications = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId("briefing")
            .setChannelName(R.string.channel_player)
            .build()
        notifications.setSmallIcon(R.drawable.ic_stat_onesignal_default)
        setMediaNotificationProvider(notifications)
        setListener(
            object : Listener {
                // Asked to play too long after the app left the screen.
                override fun onForegroundServiceStartNotAllowedException() = app.briefSession.pause()
            },
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = app.briefSession.session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = app.briefSession.session
        if (session != null) {
            addSession(session)
            app.briefSession.onServiceStarted()
        }
        super.onStartCommand(intent, flags, startId)
        if (session == null) {
            stopSelf()
        }
        // There is no brief to go on with in a new process.
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!app.briefSession.isMeantToPlay) {
            app.brief.finish()
            stopSelf()
        }
    }

    override fun onDestroy() {
        sessions.forEach(::removeSession)
        super.onDestroy()
        app.briefSession.onServiceGone()
    }
}
