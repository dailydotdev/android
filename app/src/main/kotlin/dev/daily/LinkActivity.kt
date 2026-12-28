package dev.daily

import android.app.Activity
import android.content.Intent
import android.os.Bundle

class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    private companion object {
        const val APP_LINK = "al_applink_data"
    }
}
