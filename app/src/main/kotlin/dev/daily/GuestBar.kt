package dev.daily

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

// Stands over a page that is not ours (an authorization, a checkout), with
// its address and the way out.
class GuestBar(context: Context, onClose: () -> Unit) : LinearLayout(context) {
    private val title = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.START
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(ContextCompat.getColor(context, R.color.surface))
        val size = (48 * resources.displayMetrics.density).toInt()
        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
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
        addView(close, LayoutParams(size, size))
        addView(title, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = size / 3
        })
    }

    var host: String?
        get() = title.text?.toString()
        set(value) {
            title.text = value
        }
}
