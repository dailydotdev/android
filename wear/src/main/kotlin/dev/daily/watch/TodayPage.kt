package dev.daily.watch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.daily.shared.StreakSnapshot
import dev.daily.shared.WatchBrief

@Composable
fun TodayPage(
    model: WatchModel,
    speaker: Speaker,
    listen: (List<Speaker.Item>, String) -> Unit,
    open: (String) -> Unit,
) = GlowingList(Brand.bacon) {
    val streak = model.snapshot?.streak
    val brief = model.snapshot?.brief

    item { PageTitle(stringResource(R.string.today), Brand.bacon) }
    if (!model.isSignedIn) {
        item {
            Message(
                { BrandIcon(R.drawable.ic_logo, 22.dp) },
                stringResource(R.string.sign_in_title),
                stringResource(R.string.sign_in_message),
            )
        }
        return@GlowingList
    }
    // None for a member who turned streaks off.
    if (streak != null) {
        item { Streak(streak) }
    }
    if (brief != null) {
        item { BriefCard(brief) { open(Routes.brief(brief.id)) } }
        item { ListenButton(speaker, brief.id, brief.spoken, listen = listen) }
    } else if (streak == null) {
        item { Message(null, null, stringResource(R.string.next_briefing)) }
    }
}

@Composable
private fun TransformingLazyColumnItemScope.BriefCard(brief: WatchBrief, onClick: () -> Unit) {
    val spec = rememberTransformationSpec()
    Card(
        onClick,
        Modifier.fillMaxWidth().transformedHeight(this, spec),
        colors = cardColors(),
        transformation = SurfaceTransformation(spec),
    ) {
        Row(
            Modifier.semantics(mergeDescendants = true) { },
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            BrandIcon(R.drawable.ic_briefing, 28.dp, tint = Color.Unspecified)
            Column {
                Text(stringResource(R.string.your_briefing), style = MaterialTheme.typography.titleMedium)
                Text(brief.title, color = Brand.secondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Streak(streak: StreakSnapshot) {
    val context = LocalContext.current
    // The day can turn while this is on screen.
    val state = streak.stateAt(rememberNow())
    val count = streak.days(context, state)
    val message = stringResource(
        when (state) {
            StreakSnapshot.State.SAFE -> R.string.streak_safe
            StreakSnapshot.State.DUE -> R.string.streak_due
            StreakSnapshot.State.UNKNOWN -> R.string.streak_unknown
        },
    )
    val spoken = listOfNotNull(
        stringResource(R.string.reading_streak),
        count.takeIf { state != StreakSnapshot.State.UNKNOWN },
        message,
    ).joinToString(". ")
    Column(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).clearAndSetSemantics { contentDescription = spoken },
        Arrangement.spacedBy(2.dp),
        Alignment.CenterHorizontally,
    ) {
        BrandIcon(streakIcon(state), 36.dp, tint = Brand.bacon)
        Text(count, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.displaySmall)
        Text(
            message,
            Modifier.padding(horizontal = 10.dp),
            color = Brand.secondary,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}
