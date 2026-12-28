package dev.daily.watch

import android.media.AudioManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import kotlin.math.abs

// What plays, and its buttons. The crown is the volume.
@Composable
fun PlayerScreen(speaker: Speaker, close: () -> Unit) {
    val item = speaker.current
    if (item == null) {
        // The end of the list, or a list from before the app was restarted.
        LaunchedEffect(Unit) { close() }
        return
    }
    Glow(if (speaker.playlistId == Speaker.HEADLINES) Brand.blueCheese else Brand.cabbage) {
        ScreenScaffold { padding ->
            Column(
                Modifier.fillMaxSize().crownVolume().padding(padding),
                Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally,
            ) {
                Text(
                    item.title,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerButton(R.drawable.ic_previous, R.string.previous, enabled = speaker.index > 0) {
                        speaker.move(-1)
                    }
                    PlayerButton(
                        if (speaker.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                        if (speaker.isPlaying) R.string.pause else R.string.play,
                        isMain = true,
                        onClick = speaker::toggle,
                    )
                    PlayerButton(R.drawable.ic_next, R.string.next, enabled = speaker.hasNext) { speaker.move(1) }
                }
                Text(speaker.position, color = Brand.secondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PlayerButton(
    @DrawableRes icon: Int,
    label: Int,
    enabled: Boolean = true,
    isMain: Boolean = false,
    onClick: () -> Unit,
) = IconButton(
    onClick,
    Modifier.size(
        when {
            isMain -> IconButtonDefaults.LargeButtonSize
            // Three of them fill the smallest screens.
            LocalConfiguration.current.screenWidthDp < 192 -> IconButtonDefaults.SmallButtonSize
            else -> IconButtonDefaults.DefaultButtonSize
        },
    ),
    enabled = enabled,
    colors = IconButtonDefaults.iconButtonColors(
        containerColor = if (isMain) Color.White else Brand.card,
        contentColor = if (isMain) Color.Black else Color.White,
    ),
) {
    Icon(painterResource(icon), stringResource(label), Modifier.size(if (isMain) 36.dp else 26.dp))
}

@Composable
private fun Modifier.crownVolume(): Modifier {
    val audio = LocalContext.current.getSystemService(AudioManager::class.java)
    val focus = remember { FocusRequester() }
    var turned by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    return onRotaryScrollEvent {
        turned += it.verticalScrollPixels
        if (abs(turned) >= PIXELS_PER_STEP) {
            val step = if (turned > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            // The system shows how loud it is.
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, step, AudioManager.FLAG_SHOW_UI)
            turned = 0f
        }
        true
    }.focusRequester(focus).focusable()
}

private const val PIXELS_PER_STEP = 48f
