package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.reelBlocker

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.data.models.ReelBlocker
import neth.iecal.curbox.data.models.ReelCountConfig
import neth.iecal.curbox.data.models.ReelTimeConfig
import neth.iecal.curbox.data.models.ReelUsageConfig
import neth.iecal.curbox.data.models.ReelBlockerConfig
import neth.iecal.curbox.data.models.upgradeLegacyConfig
import neth.iecal.curbox.data.models.AppBlockerWarningScreenConfig
import neth.iecal.curbox.utils.DataStoreManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neth.iecal.curbox.data.models.migratedBlockedPackages
import neth.iecal.curbox.hardcoded.ReelAppConfig

class ReelBlockerViewModel(application: Application) : AndroidViewModel(application) {
    private val dataStoreManager = DataStoreManager(application)
    private val _reelBlockerConfig = MutableStateFlow(ReelBlocker())
    val reelBlockerConfig: StateFlow<ReelBlocker> = _reelBlockerConfig
    private val _temporaryDisableAvailable = MutableStateFlow(true)
    val temporaryDisableAvailable: StateFlow<Boolean> = _temporaryDisableAvailable
    private var blockedPackagesMigrationAttempted = false

    init {
        viewModelScope.launch {
            dataStoreManager.settingsForEditing.collectLatest { settings ->
                val stored = settings.reelBlockerConfig.upgradeLegacyConfig()
                _reelBlockerConfig.value = stored
                _temporaryDisableAvailable.value = !settings.settingsChangeDelayConfig2.isEnabled
                if (stored.blockedPackages == null && !blockedPackagesMigrationAttempted) {
                    blockedPackagesMigrationAttempted = true
                    val installed = withContext(Dispatchers.IO) { installedPackages() }
                    stored.migratedBlockedPackages(installed)
                        ?.let { dataStoreManager.updateReelBlockerConfig(it) }
                }
            }
        }
    }


    private fun requestReelBlockerRefresh() {
        // The receiver is not exported, so the broadcast is addressed to this app: an implicit
        // broadcast would be refused, and lint says so too.
        val intent = Intent(neth.iecal.curbox.blockers.ReelBlocker.INTENT_ACTION_REFRESH_REEL_BLOCKER)
        application.sendBroadcast(intent.setPackage(application.packageName))
    }
    private fun updateConfig(newConfig: ReelBlocker) {
        viewModelScope.launch {
            dataStoreManager.updateReelBlockerConfig(newConfig)
            requestReelBlockerRefresh()
        }
    }

    fun setIsActive(isActive: Boolean) {
        updateConfig(
            _reelBlockerConfig.value.copy(
                isActive = isActive,
                temporarilyDisabledUntilMs = 0L
            )
        )
    }

    fun temporarilyDisable(durationMinutes: Long) {
        viewModelScope.launch {
            if (dataStoreManager.temporarilyDisableReelBlocker(durationMinutes)) {
                requestReelBlockerRefresh()
            }
        }
    }

    fun updateWarningConfig(config: AppBlockerWarningScreenConfig) {
        updateConfig(_reelBlockerConfig.value.copy(warningScreenConfig = config))
    }

    fun updateBlockedPackages(packages: List<String>) {
        updateConfig(
            _reelBlockerConfig.value.copy(
                blockedPackages = packages.distinct().sorted(),
                excludedPackages = emptyList()
            )
        )
    }

    private fun installedPackages(): Set<String> = try {
        getApplication<Application>().packageManager.getInstalledPackages(0)
            .mapTo(HashSet()) { it.packageName }
    } catch (_: Throwable) {
        ReelAppConfig.reelData.keys
    }

    fun setAllowInstagramReelsFromDmInbox(allow: Boolean) {
        viewModelScope.launch {
            dataStoreManager.updateAllowInstagramReelsFromDmInbox(allow)
            requestReelBlockerRefresh()
        }
    }

    fun getReelTimeConfig(): ReelTimeConfig {
        return _reelBlockerConfig.value.config?.schedule ?: ReelTimeConfig()
    }

    fun saveReelTimeConfig(config: ReelTimeConfig) {
        val current = _reelBlockerConfig.value.config ?: ReelBlockerConfig()
        updateConfig(_reelBlockerConfig.value.copy(config = current.copy(schedule = config)))
    }

    fun getReelUsageConfig(): ReelUsageConfig {
        return _reelBlockerConfig.value.config?.usage ?: ReelUsageConfig()
    }

    fun saveReelUsageConfig(config: ReelUsageConfig) {
        val current = _reelBlockerConfig.value.config ?: ReelBlockerConfig()
        updateConfig(_reelBlockerConfig.value.copy(config = current.copy(usage = config)))
    }

    fun getReelCountConfig(): ReelCountConfig {
        return _reelBlockerConfig.value.config?.reelCount ?: ReelCountConfig()
    }

    fun saveReelCountConfig(config: ReelCountConfig) {
        val current = _reelBlockerConfig.value.config ?: ReelBlockerConfig()
        updateConfig(_reelBlockerConfig.value.copy(config = current.copy(reelCount = config)))
    }
}
