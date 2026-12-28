package dev.daily.shared

import android.annotation.SuppressLint
import android.content.SharedPreferences

// Posts to save that the watch asked for, kept until the API has them. A
// process can end at any point, and saving a post twice does no harm.
class SaveQueue(private val store: SharedPreferences) {
    private data class Save(val memberId: String, val postId: String)

    // An id has no space in it. Written before this returns: after that, the
    // watch forgets about the save.
    @Synchronized
    fun add(memberId: String, postId: String) = write((all() + Save(memberId, postId)).distinct())

    // What another member of this phone asked for is not theirs to have.
    suspend fun drain(memberId: String, send: suspend (postIds: List<String>) -> Unit): Boolean {
        update { it.memberId == memberId }
        var hasSent = false
        while (true) {
            val batch = all().filter { it.memberId == memberId }.take(BATCH)
            if (batch.isEmpty()) {
                return hasSent
            }
            // Throws when it is worth another try, which keeps them here.
            send(batch.map(Save::postId))
            update { it !in batch }
            hasSent = true
        }
    }

    fun clear() = update { false }

    @Synchronized
    private fun update(shouldKeep: (Save) -> Boolean) {
        val saves = all()
        val kept = saves.filter(shouldKeep)
        if (kept != saves) write(kept)
    }

    private fun all(): List<Save> = store.getString(KEY, null).orEmpty().lines()
        .mapNotNull { line -> line.split(' ').takeIf { it.size == 2 }?.let { Save(it[0], it[1]) } }

    @SuppressLint("ApplySharedPref")
    private fun write(saves: List<Save>) {
        store.edit().putString(KEY, saves.joinToString("\n") { "${it.memberId} ${it.postId}" }).commit()
    }

    private companion object {
        const val KEY = "pending_saves"
        const val BATCH = 10
    }
}
