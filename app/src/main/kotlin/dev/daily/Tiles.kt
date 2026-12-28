package dev.daily

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

// A button in Quick Settings that opens a page.
abstract class LinkTile : TileService() {
    protected abstract val page: Uri

    override fun onStartListening() {
        qsTile?.apply {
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
}

class SearchTile : LinkTile() {
    override val page get() = Links.search
}
