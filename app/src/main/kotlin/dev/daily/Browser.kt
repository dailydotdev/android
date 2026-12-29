package dev.daily

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import androidx.core.content.ContextCompat
import androidx.core.net.toUri

object Browser {
    private const val TWA_CATEGORY = "androidx.browser.trusted.category.TrustedWebActivities"

    // The browser the old app ran in: the default one if it supports Trusted
    // Web Activities, else the first that does. The session lives there.
    fun packageOfOldApp(context: Context): String? = customTabPackages(context, TWA_CATEGORY).firstOrNull()

    // The browser a tab opens in.
    fun tabPackage(context: Context): String? = customTabPackages(context).firstOrNull()

    private fun customTabPackages(context: Context, category: String? = null): List<String> {
        val packages = context.packageManager
        val view = Intent(Intent.ACTION_VIEW, "https://example.com".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val default = packages.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
        val services = packages.queryIntentServices(
            Intent(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION),
            PackageManager.GET_RESOLVED_FILTER,
        )
        return services
            .filter { category == null || it.filter?.hasCategory(category) == true }
            .map { it.serviceInfo.packageName }
            .sortedByDescending { it == default }
    }

    fun openTab(activity: Activity, uri: Uri, browserPackage: String? = null): Boolean {
        val background = ContextCompat.getColor(activity, R.color.background)
        val tab = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setDefaultColorSchemeParams(
                CustomTabColorSchemeParams.Builder().setToolbarColor(background).build(),
            )
            .build()
        // Never null: without a package the system may resolve one of our own
        // links straight back to this app.
        tab.intent.setPackage(browserPackage ?: tabPackage(activity))
        if (Config.isShell(uri)) {
            tab.intent.putExtra(Intent.EXTRA_REFERRER, referrer(activity))
        }
        return start(activity) { tab.launchUrl(activity, uri) } ||
            (browserPackage == null && openOutside(activity, uri))
    }

    // Tells our own pages that the app opened them.
    fun referrer(context: Context): Uri = "android-app://${context.packageName}".toUri()

    fun openOutside(activity: Activity, uri: Uri): Boolean = start(activity) {
        activity.startActivity(
            Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE),
        )
    }

    // The app's page in the phone's own store, or on the web without one.
    fun openStore(activity: Activity, packageName: String): Boolean =
        openOutside(activity, "market://details?id=$packageName".toUri()) ||
            openOutside(activity, "https://play.google.com/store/apps/details?id=$packageName".toUri())

    // Mail, the store, another app: only what the page could open in a
    // browser, never a component it names or one that is not exported to it.
    fun openApp(activity: Activity, url: String): Boolean {
        val uri = url.toUri()
        if (uri.scheme?.lowercase() in setOf("file", "content", "javascript", "data", "about")) {
            return false
        }
        val intent = try {
            if (uri.scheme?.lowercase() == "intent") {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
        } catch (_: java.net.URISyntaxException) {
            return false
        }
        val fallback = intent.getStringExtra("browser_fallback_url")
        val safe = Intent(Intent.ACTION_VIEW, intent.data)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setPackage(intent.`package`)
        if (safe.data?.scheme?.lowercase() in setOf("file", "content")) {
            return false
        }
        if (start(activity) { activity.startActivity(safe) }) {
            return true
        }
        val fallbackUri = fallback?.toUri()?.takeIf(Config::isWeb) ?: return false
        return openTab(activity, fallbackUri)
    }

    private fun start(activity: Activity, launch: () -> Unit): Boolean = try {
        launch()
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
