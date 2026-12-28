package dev.daily

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

// Pages of the webapp that something outside the app's screen opens: a
// widget, a tile, a shortcut, a notification.
object Links {
    private const val READY_TO_TYPE = "spotlight"

    val home: Uri get() = Config.baseUri
    val happeningNow: Uri get() = page("highlights")
    val briefing: Uri get() = page("briefing")
    val bookmarks: Uri get() = page("bookmarks")

    // Opens with the search field ready to type in.
    val search: Uri
        get() = page("search/posts").buildUpon().appendQueryParameter(READY_TO_TYPE, "1").build()

    fun isReadyToType(uri: Uri) = uri.getQueryParameter(READY_TO_TYPE) == "1"

    fun post(slug: String): Uri = Config.baseUri.buildUpon().path("posts").appendPath(slug).build()

    fun messages(userId: String): Uri =
        page("messages").buildUpon().appendPath(userId).build()

    fun compose(link: String): Uri =
        page("squads/create").buildUpon().appendQueryParameter("link", link).build()

    private fun page(path: String): Uri = Config.baseUri.buildUpon().path(path).build()

    // Through LinkActivity, which clears a browser tab standing over the app.
    fun intent(context: Context, uri: Uri, campaign: String): Intent =
        Intent(context, LinkActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(
                uri.buildUpon()
                    .appendQueryParameter("utm_source", "android")
                    .appendQueryParameter("utm_campaign", campaign)
                    .build(),
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun pending(context: Context, uri: Uri, campaign: String): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            intent(context, uri, campaign),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
