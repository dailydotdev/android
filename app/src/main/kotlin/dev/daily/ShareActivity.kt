package dev.daily

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import dev.daily.LinkSaver.Outcome
import dev.daily.ShareModel.Step
import kotlinx.coroutines.launch

// daily.dev in the system share sheet: bookmarks the link, or opens the app to
// post it. Stands over the app that shared it and is gone once left, as the
// share sheet itself is.
class ShareActivity : ComponentActivity() {
    private val model by viewModels<ShareModel>()
    private val link by lazy { SharedLink.from(intent) }
    private lateinit var sheet: ShareSheet

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app behind is dimmed whatever its colors, the sheet has the
        // theme's.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        sheet = ShareSheet(this, ::finish)
        val root = FrameLayout(this).apply {
            addView(sheet, ShareSheet.layoutParams(context))
            // A stray tap must not hide how the save went.
            setOnClickListener { if (model.step.value != Step.Saving) finish() }
            // For a finger only: the sheet has a close button.
            isFocusable = false
            importantForAccessibility = FrameLayout.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        setContentView(root, ViewGroup.LayoutParams(MATCH, MATCH))
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.updatePadding(bars.left, bars.top, bars.right)
            sheet.bottomInset = bars.bottom
            WindowInsetsCompat.CONSUMED
        }
        if (savedInstanceState == null) {
            sheet.doOnPreDraw {
                it.translationY = it.height.toFloat()
                it.animate().translationY(0f)
            }
        }

        val link = link
        if (link == null) {
            sheet.show(R.string.share_no_link, primary = ShareSheet.Action(R.string.close, ::finish))
        } else {
            lifecycleScope.launch { model.step.collect { show(it, link) } }
        }
    }

    override fun onResume() {
        super.onResume()
        model.isInFront = true
    }

    override fun onPause() {
        model.isInFront = false
        super.onPause()
    }

    private fun show(step: Step, link: String) {
        val notNow = ShareSheet.Action(R.string.share_not_now, ::finish)
        when (step) {
            Step.Choosing -> sheet.show(
                R.string.share_title,
                message = link,
                note = getString(R.string.share_only_known),
                primary = ShareSheet.Action(R.string.share_save, R.drawable.ic_bookmarks) { model.save(link) },
                secondary = ShareSheet.Action(R.string.share_post, R.drawable.ic_new_post) { post(link) },
            )
            Step.Saving -> sheet.show(R.string.share_saving, message = link, isBusy = true)
            is Step.Ended -> when (step.outcome) {
                Outcome.SAVED -> sheet.show(
                    R.string.share_saved,
                    getString(R.string.share_saved_message),
                    primary = ShareSheet.Action(R.string.share_view_bookmarks) { open(Links.bookmarks) },
                    secondary = ShareSheet.Action(R.string.share_done, ::finish),
                )
                Outcome.NOT_ON_DAILY -> sheet.show(
                    R.string.share_unknown,
                    getString(R.string.share_unknown_message),
                    primary = ShareSheet.Action(R.string.share_post_it) { post(link) },
                    secondary = notNow,
                )
                Outcome.SIGNED_OUT -> sheet.show(
                    R.string.share_signed_out,
                    getString(R.string.share_signed_out_message),
                    primary = ShareSheet.Action(R.string.share_open_app) { open(Links.home) },
                    secondary = notNow,
                )
                Outcome.UNREACHABLE -> sheet.show(
                    R.string.share_unreachable,
                    getString(R.string.offline_message),
                    primary = ShareSheet.Action(R.string.retry) { model.save(link) },
                    // A slow site can be to blame rather than the connection.
                    secondary = ShareSheet.Action(R.string.share_post) { post(link) },
                )
            }
        }
    }

    // The composer asks for a sign-in by itself.
    private fun post(link: String) = open(Links.compose(link))

    private fun open(page: Uri) {
        // A second tap while the app is opening.
        if (isFinishing) {
            return
        }
        startActivity(Links.intent(this, page, CAMPAIGN))
        finish()
    }

    private companion object {
        const val CAMPAIGN = "share_target"
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    }
}
