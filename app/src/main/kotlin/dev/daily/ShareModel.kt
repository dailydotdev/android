package dev.daily

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// What the share sheet is at. Outlives a rotation, so a save is sent once.
class ShareModel @JvmOverloads constructor(
    application: Application,
    private val saver: LinkSaver = LinkSaver.asMember(),
) : AndroidViewModel(application) {
    sealed interface Step {
        data object Choosing : Step
        data object Saving : Step
        data class Ended(val outcome: LinkSaver.Outcome) : Step
    }

    // Not the model's own scope: a save goes on when the sheet is closed.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow<Step>(Step.Choosing)
    val step: StateFlow<Step> = current.asStateFlow()

    // Whether the member is looking at the sheet.
    var isInFront = false

    fun save(link: String) {
        if (current.value == Step.Saving) {
            return
        }
        current.value = Step.Saving
        scope.launch {
            val outcome = saver.save(link)
            current.value = Step.Ended(outcome)
            if (!isInFront) {
                val isSaved = outcome == LinkSaver.Outcome.SAVED
                Toast.makeText(
                    getApplication(),
                    if (isSaved) R.string.share_saved else R.string.share_not_saved,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}
