package dev.daily.watch

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.FailureConfirmationDialog
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeaderDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OpenOnPhoneDialog
import androidx.wear.compose.material3.OpenOnPhoneDialogDefaults
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.confirmationDialogCurvedText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.compose.material3.openOnPhoneDialogCurvedText
import dev.daily.shared.WatchPost
import kotlinx.coroutines.launch

// `key` is a slug or an id: a link can be to a post the watch has not seen.
@Composable
fun PostScreen(key: String, model: WatchModel, speaker: Speaker, listen: (List<Speaker.Item>, String) -> Unit) {
    // Kept, as the feed can move on while the post is on screen.
    var post by remember(key) { mutableStateOf(model.knownPost(key)) }
    var isMissing by remember(key) { mutableStateOf(false) }
    var attempt by remember(key) { mutableStateOf(0) }

    LaunchedEffect(key, attempt) {
        if (post == null) {
            isMissing = false
            post = model.loadPost(key)
            isMissing = post == null
        }
        post?.let(model::markRead)
    }

    val readOnPhone = rememberReadOnPhone(key, model)
    when (val known = post) {
        null -> GlowingList(Brand.cabbage) {
            item {
                if (isMissing) {
                    Message(null, stringResource(R.string.post_not_found), null) {
                        SmallButton(stringResource(R.string.retry)) { attempt += 1 }
                    }
                } else {
                    Loading()
                }
            }
            // The post of a private squad is only for the phone, which is
            // signed in.
            if (isMissing) {
                item { WideButton(stringResource(R.string.read_on_phone), R.drawable.ic_phone, onClick = readOnPhone) }
            }
        }
        else -> Post(known, model, speaker, listen)
    }
}

@Composable
private fun Post(
    post: WatchPost,
    model: WatchModel,
    speaker: Speaker,
    listen: (List<Speaker.Item>, String) -> Unit,
) {
    val readOnPhone = rememberReadOnPhone(post.post, model)

    GlowingList(Brand.cabbage) {
        item {
            val spoken = listOfNotNull(
                post.source,
                post.readTime?.let { stringResource(R.string.read_time_spoken, it) },
            ).joinToString(", ")
            Body(
                listOfNotNull(post.source, post.readTime?.let { stringResource(R.string.read_time, it) })
                    .joinToString(" · "),
                Modifier
                    .minimumVerticalContentPadding(ListHeaderDefaults.minimumTopListContentPadding, 0.dp)
                    // The top of a round screen has little room at its sides.
                    .padding(horizontal = 24.dp)
                    .semantics { contentDescription = spoken },
                Brand.secondary,
                MaterialTheme.typography.bodySmall,
                TextAlign.Center,
            )
        }
        item {
            Body(
                post.title,
                Modifier.padding(horizontal = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                align = TextAlign.Center,
            )
        }
        item { ListenButton(speaker, post.id, listOf(post.spoken), listen = listen) }
        if (post.summary.isNotEmpty()) {
            item {
                Body(
                    stringResource(R.string.tldr),
                    Modifier.padding(top = 4.dp).semantics { heading() },
                    Brand.cabbage,
                    MaterialTheme.typography.titleSmall,
                )
            }
            item { Body(post.summary) }
        }
        if (model.isSignedIn) {
            item { SaveButton(post, model) }
        }
        item {
            WideButton(stringResource(R.string.read_on_phone), R.drawable.ic_phone, onClick = readOnPhone)
        }
    }
}

// Opens a post on the phone, and says how that went.
@Composable
private fun rememberReadOnPhone(key: String, model: WatchModel): () -> Unit {
    var isOpened by remember { mutableStateOf(false) }
    var isUnreachable by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val lookAtPhone = stringResource(R.string.look_at_phone)
    val openedStyle = OpenOnPhoneDialogDefaults.curvedTextStyle
    OpenOnPhoneDialog(
        visible = isOpened,
        onDismissRequest = { isOpened = false },
        curvedText = { openOnPhoneDialogCurvedText(lookAtPhone, openedStyle) },
    )
    val unreachable = stringResource(R.string.phone_unreachable)
    val unreachableStyle = ConfirmationDialogDefaults.curvedTextStyle
    FailureConfirmationDialog(
        visible = isUnreachable,
        onDismissRequest = { isUnreachable = false },
        curvedText = { confirmationDialogCurvedText(unreachable, unreachableStyle) },
    )
    return {
        scope.launch {
            if (model.openOnPhone(key)) isOpened = true else isUnreachable = true
        }
    }
}

@Composable
fun BriefScreen(
    id: String,
    model: WatchModel,
    speaker: Speaker,
    listen: (List<Speaker.Item>, String) -> Unit,
    close: () -> Unit,
) {
    val memberId = remember { model.snapshot?.memberId }
    // Kept, as the next one can come while this one is on screen.
    val brief = remember(id) { model.knownBrief(id) }
    // Whose it is may have signed out.
    if (brief == null || model.snapshot?.memberId != memberId) {
        LaunchedEffect(Unit) { close() }
        return
    }
    GlowingList(Brand.cabbage) {
        item { PageTitle(stringResource(R.string.briefing), Brand.cabbage) }
        item { ListenButton(speaker, brief.id, brief.spoken, listen = listen) }
        item {
            Body(
                brief.title,
                Modifier.padding(horizontal = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                align = TextAlign.Center,
            )
        }
        items(brief.passages) { Body(it, Modifier.padding(vertical = 2.dp)) }
    }
}

@Composable
private fun Body(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    align: TextAlign = TextAlign.Start,
) = Text(text, modifier.fillMaxWidth(), color, style = style, textAlign = align)

@Composable
private fun TransformingLazyColumnItemScope.SaveButton(post: WatchPost, model: WatchModel) {
    val haptics = LocalHapticFeedback.current
    val isSaved = model.isSaved(post)
    WideButton(
        stringResource(if (isSaved) R.string.saved else R.string.save),
        if (isSaved) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark,
        // The webapp's color for bookmarks.
        if (isSaved) Brand.bun else Color.White,
    ) {
        if (!isSaved) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            model.save(post)
        }
    }
}

@Composable
private fun TransformingLazyColumnItemScope.WideButton(
    label: String,
    @DrawableRes icon: Int,
    color: Color = Color.White,
    onClick: () -> Unit,
) {
    val spec = rememberTransformationSpec()
    Button(
        onClick,
        Modifier.fillMaxWidth().transformedHeight(this, spec),
        icon = { Icon(painterResource(icon), null, Modifier.size(ButtonDefaults.IconSize)) },
        colors = ButtonDefaults.buttonColors(
            containerColor = Brand.card,
            contentColor = color,
            iconColor = color,
        ),
        transformation = SurfaceTransformation(spec),
    ) {
        Text(label)
    }
}
