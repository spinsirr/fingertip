package dev.fingertip.ui

import android.app.Application
import android.content.Intent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.fingertip.data.BlockRules
import dev.fingertip.data.BlockedApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.text.Collator
import kotlin.math.roundToInt

data class BlockedAppRow(val packageName: String, val label: String, val icon: ImageBitmap, val blocked: Boolean, val protected: Boolean)

data class BlockedAppsUiState(val blocked: List<BlockedAppRow>, val others: List<BlockedAppRow>, val loaded: Boolean) {
    companion object {
        val Loading = BlockedAppsUiState(emptyList(), emptyList(), loaded = false)
    }
}

class BlockedAppsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val installed = MutableStateFlow<List<InstalledApp>?>(null)

    val uiState: StateFlow<BlockedAppsUiState> = combine(installed, BlockedApps.choices) { apps, choices ->
        if (apps == null) return@combine BlockedAppsUiState.Loading
        val (blocked, others) = apps.map {
            BlockedAppRow(it.packageName, it.label, it.icon, BlockRules.isBlocked(it.packageName, it.label, choices),
                BlockRules.protected(it.packageName, it.label))
        }.partition { it.blocked }
        BlockedAppsUiState(blocked, others, loaded = true)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, BlockedAppsUiState.Loading)

    suspend fun reload() {
        installed.value = withContext(Dispatchers.IO) { readApps() }
    }

    val choices = BlockedApps.choices
    fun setLockNotifications(enabled: Boolean) = BlockedApps.setLockNotifications(enabled)

    fun setBlocked(packageName: String, blocked: Boolean) = BlockedApps.setBlocked(packageName, blocked)

    private fun readApps(): List<InstalledApp> {
        val pm = app.packageManager
        val iconPx = (ICON_DP * app.resources.displayMetrics.density).roundToInt()
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }
            .map {
                val packageName = it.activityInfo.packageName
                InstalledApp(
                    packageName = packageName,
                    label = BlockedApps.label(packageName),
                    icon = it.loadIcon(pm).toBitmap(iconPx, iconPx).asImageBitmap(),
                )
            }
            .sortedWith(compareBy(Collator.getInstance()) { it.label })
    }

    private class InstalledApp(val packageName: String, val label: String, val icon: ImageBitmap)

    private companion object {
        const val ICON_DP = 34
    }
}
