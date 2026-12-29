package dev.daily.watch

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeaderDefaults
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

// A list on a page's own light. The crown scrolls it.
@Composable
fun GlowingList(color: Color, content: TransformingLazyColumnScope.() -> Unit) = Glow(color) {
    val state = rememberTransformingLazyColumnState()
    ScreenScaffold(state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding, content = content)
    }
}

@Composable
fun TransformingLazyColumnItemScope.PageTitle(title: String, brush: Brush) = Text(
    title,
    Modifier
        .minimumVerticalContentPadding(ListHeaderDefaults.minimumTopListContentPadding, 0.dp)
        .semantics { heading() },
    style = MaterialTheme.typography.titleMedium.copy(brush = brush),
    textAlign = TextAlign.Center,
)

@Composable
fun TransformingLazyColumnItemScope.PageTitle(title: String, color: Color) = PageTitle(title, SolidColor(color))

// An icon that grows with the member's text. What it stands for is always
// written next to it, so TalkBack skips it.
@Composable
fun BrandIcon(@DrawableRes icon: Int, height: Dp, modifier: Modifier = Modifier, tint: Color = Color.White) = Icon(
    painterResource(icon),
    contentDescription = null,
    modifier.height(height * LocalDensity.current.fontScale),
    tint,
)

@Composable
fun ListenButton(
    speaker: Speaker,
    id: String,
    items: List<Speaker.Item>,
    title: String = stringResource(R.string.listen),
    listen: (List<Speaker.Item>, String) -> Unit,
) {
    val isPlaying = speaker.isPlaying && speaker.playlistId == id
    val isList = items.size > 1
    val (label, icon) = when {
        !isPlaying -> title to R.drawable.ic_headphones
        isList -> stringResource(R.string.now_playing) to R.drawable.ic_playing
        else -> stringResource(R.string.pause) to R.drawable.ic_pause
    }
    SmallButton(label, icon, enabled = items.isNotEmpty()) {
        if (isPlaying && !isList) speaker.toggle() else listen(items, id)
    }
}

@Composable
fun SmallButton(label: String, @DrawableRes icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) =
    CompactButton(
        onClick,
        icon = icon?.let { { Icon(painterResource(it), null, Modifier.size(ButtonDefaults.ExtraSmallIconSize)) } },
        enabled = enabled,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = Brand.card,
            contentColor = Color.White,
            iconColor = Color.White,
        ),
    ) {
        Text(label, maxLines = 1)
    }

// Text in the middle of a page, with what comes under it.
@Composable
fun Message(icon: (@Composable () -> Unit)?, title: String?, text: String?, more: @Composable () -> Unit = {}) =
    Column(
        // The sides of a round screen are narrow at its top and bottom.
        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterHorizontally,
    ) {
        icon?.invoke()
        title?.let { Text(it, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
        text?.let {
            Text(
                it,
                color = Brand.secondary,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        more()
    }

// A title over a line about it, which TalkBack reads as one.
@Composable
fun TitleAndCaption(title: String, caption: String, isRead: Boolean, isSaved: Boolean) {
    val unread = stringResource(R.string.unread)
    val saved = stringResource(R.string.saved)
    val spoken = listOfNotNull(title, unread.takeIf { !isRead }, caption, saved.takeIf { isSaved })
        .joinToString(", ")
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        Arrangement.spacedBy(4.dp),
    ) {
        Text(
            title,
            color = if (isRead) Brand.secondary else LocalContentColor.current,
            style = MaterialTheme.typography.titleMedium,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isRead) Box(Modifier.size(6.dp).background(Brand.cabbage, CircleShape))
            if (isSaved) BrandIcon(R.drawable.ic_bookmark_filled, 12.dp, tint = Brand.bun)
            Text(
                caption,
                color = Brand.secondary,
                maxLines = 1,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

// The time, while someone may be looking at it.
@Composable
fun rememberNow(): Instant {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(Instant.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = Instant.now()
                delay(60_000)
            }
        }
    }
    return now
}

// As short as it gets, like "5m ago".
@Composable
fun agoText(date: Instant, now: Instant): String {
    val ago = Duration.between(date, now)
    return when {
        ago.toMinutes() < 1 -> stringResource(R.string.ago_now)
        ago.toHours() < 1 -> stringResource(R.string.ago_minutes, ago.toMinutes().toInt())
        ago.toDays() < 1 -> stringResource(R.string.ago_hours, ago.toHours().toInt())
        else -> stringResource(R.string.ago_days, ago.toDays().toInt())
    }
}
