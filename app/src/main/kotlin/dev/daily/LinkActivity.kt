package dev.daily

import android.app.Activity
import android.content.Intent
import android.os.Bundle

class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getIntExtra(PUSH_ID, 0).takeIf { it != 0 }?.let { Push.dismiss(this, it) }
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
        const val PUSH_ID = "pushId"

        private const val APP_LINK = "al_applink_data"
    }
}
