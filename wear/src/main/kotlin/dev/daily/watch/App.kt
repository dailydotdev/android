package dev.daily.watch

import android.net.Uri
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import dev.daily.shared.WatchLink

enum class Page { HEADLINES, FEED, TODAY }

object Routes {
    const val PAGES = "pages"
    const val PLAYER = "player"
    const val POST = "post/{key}"
    const val BRIEF = "brief/{key}"

    fun post(key: String) = "post/${Uri.encode(key)}"

    fun brief(id: String) = "brief/${Uri.encode(id)}"
}

@Composable
fun App(model: WatchModel, speaker: Speaker, request: Request?, onDone: () -> Unit) {
    val navigation = rememberSwipeDismissableNavController()
    val pages = rememberPagerState { Page.entries.size }
    val listen = { items: List<Speaker.Item>, id: String ->
        if (speaker.play(items, id)) navigation.navigate(Routes.PLAYER)
    }

    AppScaffold {
        SwipeDismissableNavHost(navigation, startDestination = Routes.PAGES) {
            composable(Routes.PAGES) {
                Pages(pages, model, speaker, listen) { navigation.navigate(it) }
            }
            composable(Routes.POST) { entry ->
                val key = entry.arguments?.getString("key").orEmpty()
                PostScreen(key, model, speaker, listen)
            }
            composable(Routes.BRIEF) { entry ->
                val key = entry.arguments?.getString("key").orEmpty()
                BriefScreen(key, model, speaker, listen) { navigation.popBackStack() }
            }
            composable(Routes.PLAYER) {
                PlayerScreen(speaker) { navigation.popBackStack() }
            }
        }
    }

    // After the host, which has to know its screens first.
    LaunchedEffect(request) {
        when (request) {
            null -> return@LaunchedEffect
            Request.Player -> navigation.show(Routes.PLAYER)
            is Request.Link -> navigation.follow(request.link, pages, model, speaker)
        }
        onDone()
    }
}

private suspend fun NavHostController.follow(
    link: WatchLink,
    pages: PagerState,
    model: WatchModel,
    speaker: Speaker,
) = when (link) {
    is WatchLink.Post -> show(Routes.post(link.post))
    WatchLink.Today -> {
        popBackStack(Routes.PAGES, inclusive = false)
        pages.scrollToPage(Page.TODAY.ordinal)
    }
    is WatchLink.Brief -> {
        popBackStack(Routes.PAGES, inclusive = false)
        pages.scrollToPage(Page.TODAY.ordinal)
        val brief = model.awaitBrief(link.id)
        // Not if the member has opened something else by now.
        val isWaiting = currentDestination?.route == Routes.PAGES && pages.currentPage == Page.TODAY.ordinal
        if (brief != null && isWaiting) {
            navigate(Routes.brief(brief.id))
            if (link.isListening) speaker.play(brief.spoken, brief.id)
        }
        Unit
    }
}

private fun NavHostController.show(route: String) = navigate(route) { popUpTo(Routes.PAGES) }

@Composable
private fun Pages(
    state: PagerState,
    model: WatchModel,
    speaker: Speaker,
    listen: (List<Speaker.Item>, String) -> Unit,
    open: (String) -> Unit,
) = HorizontalPagerScaffold(state) {
    val isRound = LocalConfiguration.current.isScreenRound
    HorizontalPager(state) { number ->
        val page = @Composable {
            when (Page.entries[number]) {
                Page.HEADLINES -> HeadlinesPage(model, speaker, listen, open)
                Page.FEED -> FeedPage(model, speaker, listen, open)
                Page.TODAY -> TodayPage(model, speaker, listen, open)
            }
        }
        // It cuts a page to a circle, also on a square screen.
        if (isRound) AnimatedPage(number, state, content = page) else page()
    }
}
