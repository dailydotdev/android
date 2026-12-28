package dev.daily.watch

import android.content.ComponentName
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.layout.column
import androidx.wear.protolayout.layout.spacer
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.card
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.background
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.modifiers.padding
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import androidx.wear.tiles.timeline
import androidx.wear.tiles.timelineEntry
import dev.daily.shared.WatchHeadline
import dev.daily.shared.WatchLink
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

// The top headlines, a tap away from their posts. In daily.dev's colors, not
// the watch face's.
class HeadlinesTile : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = ColorScheme(primary = BLUE_CHEESE.argb, onPrimary = ON_BLUE_CHEESE.argb),
) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val model = daily.model
        withTimeoutOrNull(WatchModel.GLANCE_TIMEOUT_MS) { model.refresh(WatchModel.GLANCE_LIFETIME_MS) }
        return tile(timeline(timelineEntry(layout(model.headlines.take(HEADLINES)))), FRESHNESS)
    }

    private fun MaterialScope.layout(headlines: List<WatchHeadline>) = primaryLayout(
        titleSlot = { text(getString(R.string.happening_now).layoutString, color = BLUE_CHEESE.argb) },
        mainSlot = {
            if (headlines.isEmpty()) {
                text(getString(R.string.headline_none).layoutString, maxLines = 3)
            } else {
                val rows = headlines.flatMapIndexed { index, headline ->
                    listOfNotNull(spacer(height = dp(GAP)).takeIf { index > 0 }, row(headline))
                }
                column(*rows.toTypedArray(), width = expand(), height = expand())
            }
        },
        bottomSlot = { textEdgeButton(onClick = open(null)) { text(getString(R.string.more).layoutString) } },
    )

    private fun MaterialScope.row(headline: WatchHeadline): LayoutElement = card(
        onClick = open(WatchLink.Post(headline.post.post)),
        modifier = LayoutModifier.background(CARD.argb).contentDescription(headline.title),
        width = expand(),
        height = expand(),
        contentPadding = padding(horizontal = 12f, vertical = 1f),
    ) {
        text(
            headline.title.layoutString,
            typography = Typography.LABEL_SMALL,
            color = WHITE.argb,
            maxLines = 3,
        )
    }

    private fun open(link: WatchLink?) = clickable(
        ActionBuilders.launchAction(
            ComponentName(this, MainActivity::class.java),
            link?.let { mapOf(MainActivity.LINK to ActionBuilders.stringExtra(it.uri.toString())) }.orEmpty(),
        ),
        id = link?.uri?.toString() ?: "app",
    )

    private companion object {
        // More would be too small to read or to hit.
        const val HEADLINES = 2
        const val GAP = 4f
        val FRESHNESS = 30.minutes
    }
}

private const val WHITE = 0xFFFFFFFF.toInt()
private const val BLUE_CHEESE = 0xFF29D8E5.toInt()
private const val ON_BLUE_CHEESE = 0xFF00363B.toInt()

// The app's glow behind its translucent cards.
private const val CARD = 0xFF1B3B3F.toInt()
