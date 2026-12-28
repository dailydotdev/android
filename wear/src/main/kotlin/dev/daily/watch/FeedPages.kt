package dev.daily.watch

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.daily.shared.WatchPost
import java.time.Instant

@Composable
fun HeadlinesPage(
    model: WatchModel,
    speaker: Speaker,
    listen: (List<Speaker.Item>, String) -> Unit,
    open: (String) -> Unit,
) = GlowingList(Brand.blueCheese) {
    item(key = "title") { PageTitle(stringResource(R.string.happening_now), Brand.happeningNow) }
    if (model.headlines.isNotEmpty()) {
        item(key = "listen") {
            ListenButton(
                speaker,
                Speaker.HEADLINES,
                model.headlines.map { it.post.spoken },
                stringResource(R.string.listen_to_all),
                listen,
            )
        }
    }
    items(model.headlines, key = { "headline:${it.id}" }) {
        PostCard(it.post, it.publishedAt, model, open)
    }
    footer(model, isEmpty = model.headlines.isEmpty(), model.feedAt)
}

@Composable
fun FeedPage(
    model: WatchModel,
    speaker: Speaker,
    listen: (List<Speaker.Item>, String) -> Unit,
    open: (String) -> Unit,
) = GlowingList(Brand.cabbage) {
    item(key = "title") {
        PageTitle(stringResource(if (model.isPersonal) R.string.for_you else R.string.popular), Brand.cabbage)
    }
    if (model.posts.isNotEmpty()) {
        item(key = "listen") {
            ListenButton(
                speaker,
                Speaker.FEED,
                model.posts.map { it.spoken },
                stringResource(R.string.listen_to_all),
                listen,
            )
        }
    }
    items(model.posts, key = { "post:${it.id}" }) { PostCard(it, it.publishedAt, model, open) }
    // No date for the member's own feed, which the phone sends.
    footer(model, isEmpty = model.posts.isEmpty(), model.feedAt.takeUnless { model.isPersonal })
}

@Composable
private fun TransformingLazyColumnItemScope.PostCard(
    post: WatchPost,
    date: Instant?,
    model: WatchModel,
    open: (String) -> Unit,
) {
    val now = rememberNow()
    val haptics = LocalHapticFeedback.current
    val spec = rememberTransformationSpec()
    val isSaved = model.isSaved(post)
    // Swiping turns the page here, so holding a post is the quick way to save it.
    val save = {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        model.save(post)
    }
    Card(
        onClick = { open(Routes.post(post.post)) },
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        onLongClick = save.takeIf { model.isSignedIn && !isSaved },
        onLongClickLabel = stringResource(R.string.save),
        colors = cardColors(),
        transformation = SurfaceTransformation(spec),
    ) {
        TitleAndCaption(
            post.title,
            listOfNotNull(date?.let { agoText(it, now) }, post.source).joinToString(" · "),
            isRead = model.isRead(post),
            isSaved = isSaved,
        )
    }
}

// Under the posts, or instead of them. Says so when what is on screen comes
// from an earlier visit.
private fun TransformingLazyColumnScope.footer(model: WatchModel, isEmpty: Boolean, feedAt: Long?) =
    // Two keys: the list stays with an item it knows, and would follow this one
    // down once the posts are in.
    item(key = if (isEmpty) "empty" else "footer") {
        val offline: @Composable () -> Unit = {
            BrandIcon(R.drawable.ic_offline, 20.dp, tint = Brand.secondary)
        }
        when {
            model.isLoading || model.feed == null && !model.isOffline -> Loading()
            model.isOffline && isEmpty ->
                Message(offline, stringResource(R.string.unreachable), null) {
                    SmallButton(stringResource(R.string.retry), onClick = model::refresh)
                }
            model.isOffline -> {
                val ago = feedAt?.let { agoText(Instant.ofEpochMilli(it), rememberNow()) }
                Message(
                    offline,
                    null,
                    ago?.let { stringResource(R.string.offline_since, it) } ?: stringResource(R.string.offline),
                ) {
                    SmallButton(stringResource(R.string.retry), onClick = model::refresh)
                }
            }
            else -> Message(null, null, stringResource(R.string.nothing_here).takeIf { isEmpty }) {
                SmallButton(stringResource(R.string.refresh), onClick = model::refresh)
            }
        }
    }

@Composable
fun Loading() {
    val label = stringResource(R.string.loading)
    CircularProgressIndicator(
        Modifier.padding(8.dp).size(28.dp).clearAndSetSemantics { contentDescription = label },
    )
}
