package dev.daily.watch

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

// Shows the speaker to the system: the media controls and the buttons of
// headphones. It keeps the app running while something plays.
class ListenService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.PLAYER, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, daily.speaker.player).setSessionActivity(open).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        // Not the player, which the next service shows.
        session?.release()
        session = null
        super.onDestroy()
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
class SpeechPlayer(context: Context, private val speaker: Speaker) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val artwork = Uri.Builder().scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
        .authority(context.packageName).appendPath("${R.drawable.artwork}").build()

    fun refresh() = invalidateState()

    override fun getState(): State {
        val items = speaker.items
        return State.Builder()
            .setAvailableCommands(
                commands.buildUpon()
                    .removeIf(COMMAND_SEEK_TO_NEXT, !speaker.hasNext)
                    .removeIf(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, !speaker.hasNext)
                    .build(),
            )
            .setPlaybackState(if (items.isEmpty()) STATE_IDLE else STATE_READY)
            .setPlayWhenReady(speaker.isPlaying, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setAudioAttributes(speech)
            .setPlaylist(
                items.mapIndexed { index, item ->
                    MediaItemData.Builder(index)
                        .setMediaItem(MediaItem.Builder().setMediaId("$index").build())
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(item.title)
                                .setArtist(speaker.position)
                                .setArtworkUri(artwork)
                                .build(),
                        )
                        .build()
                },
            )
            .setCurrentMediaItemIndex(if (items.isEmpty()) C.INDEX_UNSET else speaker.index)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady != speaker.isPlaying) speaker.toggle()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        speaker.jump(mediaItemIndex)
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        speaker.stop()
        return Futures.immediateVoidFuture()
    }

    private companion object {
        val commands: Player.Commands = Player.Commands.Builder().addAll(
            COMMAND_PLAY_PAUSE,
            COMMAND_STOP,
            COMMAND_SEEK_TO_NEXT,
            COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            COMMAND_SEEK_TO_PREVIOUS,
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            COMMAND_GET_CURRENT_MEDIA_ITEM,
            COMMAND_GET_TIMELINE,
            COMMAND_GET_METADATA,
            COMMAND_GET_AUDIO_ATTRIBUTES,
        ).build()
        val speech = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
    }
}
