package dev.daily

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

// A button in Quick Settings that opens a page.
abstract class LinkTile : TileService() {
    protected abstract val page: Uri
    protected abstract val name: Int

    override fun onStartListening() {
        qsTile?.apply {
            // Whose it is goes below: one line of a tile fits two short words.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                label = getString(name)
                subtitle = getString(R.string.app_name)
            }
            // It is a button, not a switch: never lit.
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(::open) else open()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(Links.pending(this, page, CAMPAIGN))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(Links.intent(this, page, CAMPAIGN))
        }
    }

    private companion object {
        const val CAMPAIGN = "quick_settings"
    }
}

class HappeningNowTile : LinkTile() {
    override val page get() = Links.happeningNow
    override val name = R.string.happening_now
}

class SearchTile : LinkTile() {
    override val page get() = Links.search
    override val name = R.string.search
}
