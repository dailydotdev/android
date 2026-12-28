package dev.daily

import android.app.Activity
import android.content.Intent
import android.os.Bundle

class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(PushNotification.PUSH_ID)?.let { pushId ->
            val id = intent.getIntExtra(NOTIFICATION_ID, 0)
            if (Push.isShowing(this, id, pushId)) Push.dismiss(this, id)
        }
        val link = intent.data
        if (link != null && !Push.shouldSkip(link.toString())) {
            startActivity(
                Intent(this, LauncherActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .setData(link)
                    // Meta's install and ad links describe themselves there.
                    .apply { intent.getBundleExtra(APP_LINK)?.let { putExtra(APP_LINK, it) } }
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    ),
            )
        }
        finish()
    }

    companion object {
        // The push whose button opened this. Android only closes a push by
        // itself when the push is tapped, not its button.
        const val NOTIFICATION_ID = "notificationId"

        private const val APP_LINK = "al_applink_data"
    }
}
