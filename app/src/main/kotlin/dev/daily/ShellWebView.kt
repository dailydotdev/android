package dev.daily

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.view.MotionEvent
import android.webkit.WebView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

// The app's web view. While the reading drawer is down, the page is
// see-through above the drawer, and touches there belong to the article
// behind it. The web layer reports that line in document points.
class ShellWebView(context: Context) : WebView(context) {
    var passthroughBoundary: Float? = null

    // Pieces of the page over the article that keep their touches (a toast).
    var touchIslands: List<RectF> = emptyList()

    // True once a pull has nothing left to scroll, whatever scrolls under the
    // finger: the page itself or a list inside it.
    var isPulledPastTop = false
        private set

    private val density = resources.displayMetrics.density

    fun passesThrough(x: Float, y: Float): Boolean {
        val boundary = passthroughBoundary ?: return false
        val pageX = x / density
        val pageY = y / density
        return pageY + scrollY / density < boundary &&
            touchIslands.none { it.contains(pageX, pageY) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            isPulledPastTop = false
        }
        return super.onTouchEvent(event)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && scrollY <= 0) {
            isPulledPastTop = true
        }
    }
}

class ShellRefreshLayout(context: Context, private val shell: ShellWebView) :
    SwipeRefreshLayout(context) {

    init {
        // Wrapping its content, a web view counts every `vh` as zero.
        addView(shell, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        setOnChildScrollUpCallback { _, _ -> !shell.isPulledPastTop }
    }

    // Not taken here, a touch goes on to the view behind: the article.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && shell.passesThrough(event.x, event.y)) {
            return false
        }
        return super.dispatchTouchEvent(event)
    }
}

// The article behind the reading drawer. It reports only the reader's own
// scrolling, not a page that scrolls itself while it loads.
class ArticleWebView(context: Context) : WebView(context) {
    var onReaderScroll: ((y: Int) -> Unit)? = null

    private var isTouching = false
    private var lastReaderScrollAt = 0L

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> isTouching = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isTouching = false
                lastReaderScrollAt = event.eventTime
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        val now = android.os.SystemClock.uptimeMillis()
        // A fling is the scrolling that follows a finger without a pause.
        if (isTouching || now - lastReaderScrollAt < FLING_GAP_MS) {
            lastReaderScrollAt = now
            onReaderScroll?.invoke(top.coerceAtLeast(0))
        }
    }

    private companion object {
        const val FLING_GAP_MS = 100
    }
}
