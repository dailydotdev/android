package dev.daily

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat

// A panel at the bottom of the screen: a title, a message and up to two
// buttons. It scrolls, for a phone on its side or large text.
@SuppressLint("ViewConstructor")
class ShareSheet(context: Context, onClose: () -> Unit) : ScrollView(context) {
    class Action(val label: Int, val icon: Int, val run: () -> Unit) {
        constructor(label: Int, run: () -> Unit) : this(label, 0, run)
    }

    private val paper = color(R.color.sheet_background)
    private val strong = color(R.color.sheet_text)
    private val soft = color(R.color.sheet_text_secondary)

    private val title = text(20f, strong).apply {
        typeface = Typeface.DEFAULT_BOLD
        ViewCompat.setAccessibilityHeading(this, true)
        // The same view all along, so a screen reader tells how the save went.
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val message = text(15f, soft).apply {
        maxLines = 4
        ellipsize = TextUtils.TruncateAt.END
    }
    private val busy = ProgressBar(context).apply { indeterminateTintList = ColorStateList.valueOf(strong) }
    private val primary = button(strong, paper)
    private val secondary = button(ColorUtils.setAlphaComponent(strong, 0x1F), strong)
    private val note = text(13f, soft)

    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(soft)
            contentDescription = context.getString(R.string.close)
            val ripple = TypedValue()
            context.theme.resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless,
                ripple,
                true,
            )
            setBackgroundResource(ripple.resourceId)
            setOnClickListener { onClose() }
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(close, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        addView(header, row(0).apply { marginEnd = dp(-12) })
        addView(message, row(4))
        addView(busy, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            topMargin = dp(24)
            gravity = Gravity.CENTER_HORIZONTAL
        })
        addView(primary, row(20))
        addView(secondary, row(12))
        addView(note, row(16))
    }

    // The sheet reaches under the navigation bar, what is on it does not.
    var bottomInset = 0
        set(value) {
            field = value
            column.updatePadding(bottom = dp(24) + value)
        }

    init {
        val corner = dp(20).toFloat()
        background = GradientDrawable().apply {
            setColor(paper)
            cornerRadii = floatArrayOf(corner, corner, corner, corner, 0f, 0f, 0f, 0f)
        }
        clipToOutline = true
        column.setPadding(dp(24), dp(12), dp(24), dp(24))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, WRAP))
    }

    fun show(
        titleId: Int,
        message: String? = null,
        note: String? = null,
        isBusy: Boolean = false,
        primary: Action? = null,
        secondary: Action? = null,
    ) {
        title.setText(titleId)
        this.message.fill(message)
        this.note.fill(note)
        busy.isVisible = isBusy
        this.primary.fill(primary)
        this.secondary.fill(secondary)
    }

    private fun TextView.fill(value: String?) {
        text = value
        isVisible = value != null
    }

    private fun Button.fill(action: Action?) {
        isVisible = action != null
        if (action == null) {
            return
        }
        setText(action.label)
        setCompoundDrawablesRelativeWithIntrinsicBounds(action.icon, 0, 0, 0)
        setOnClickListener { action.run() }
    }

    private fun text(size: Float, color: Int) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
    }

    private fun button(fill: Int, ink: Int) = Button(context).apply {
        isAllCaps = false
        stateListAnimator = null
        minHeight = dp(48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(ink)
        TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(ink))
        setPadding(dp(16), dp(8), dp(16), dp(8))
        val shape = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(14).toFloat()
        }
        val ripple = ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 0x33))
        background = RippleDrawable(ripple, shape, null)
    }

    private fun row(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, WRAP)
        .apply { topMargin = dp(top) }

    private fun color(id: Int) = ContextCompat.getColor(context, id)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val MAX_WIDTH_DP = 560

        // As wide as a phone, and no wider on a tablet.
        fun layoutParams(context: Context): FrameLayout.LayoutParams {
            val resources = context.resources
            val isWide = resources.configuration.screenWidthDp > MAX_WIDTH_DP
            val width = if (isWide) {
                (MAX_WIDTH_DP * resources.displayMetrics.density).toInt()
            } else {
                ViewGroup.LayoutParams.MATCH_PARENT
            }
            return FrameLayout.LayoutParams(width, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        }
    }
}
