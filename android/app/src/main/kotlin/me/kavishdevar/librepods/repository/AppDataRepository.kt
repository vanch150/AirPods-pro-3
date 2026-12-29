package me.kavishdevar.librepods.repository

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.kavishdevar.librepods.data.app.ColorStyle
import me.kavishdevar.librepods.data.app.DesignSystem
import me.kavishdevar.librepods.data.app.NightTheme
import me.kavishdevar.librepods.database.app.AppSettingsDao
import me.kavishdevar.librepods.database.app.AppSettingsEntity
import me.kavishdevar.librepods.database.app.AppStateDao
import me.kavishdevar.librepods.database.app.AppStateEntity

class AppDataRepository(
    context: Context,
    private val settingsDao: AppSettingsDao,
    private val stateDao: AppStateDao,
) {
    private val bootstrapPrefs = context.applicationContext.getSharedPreferences(
        "app_bootstrap_cache",
        Context.MODE_PRIVATE
    )
    private val initialized = CompletableDeferred<Unit>()
    private val settingsMutex = Mutex()
    private val stateMutex = Mutex()

    val hasBootstrapCache: Boolean =
        bootstrapPrefs.contains("hasCompletedOnboarding") && bootstrapPrefs.contains("designSystem")

    suspend fun awaitInitialized() {
        initialized.await()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _settings = MutableStateFlow(loadBootstrapSettings())
    val settings: StateFlow<AppSettingsEntity> = _settings.asStateFlow()

    private val _state = MutableStateFlow(loadBootstrapState())
    val state: StateFlow<AppStateEntity> = _state.asStateFlow()

    init {
        scope.launch {
            try {
                settingsMutex.withLock {
                    val dbSettings = settingsDao.get() ?: AppSettingsEntity()
                    _settings.value = dbSettings
                    saveBootstrapSettings(dbSettings)
                }
                stateMutex.withLock {
                    val dbState = stateDao.get() ?: AppStateEntity()
                    _state.value = dbState
                    saveBootstrapState(dbState)
                }
            } finally {
                initialized.complete(Unit)
            }
        }
    }

    private fun loadBootstrapSettings(): AppSettingsEntity {
        val default = AppSettingsEntity()
        if (!bootstrapPrefs.contains("designSystem")) return default
        val nightMode = NightTheme.entries.getOrNull(bootstrapPrefs.getInt("nightMode", default.nightMode.ordinal)) ?: default.nightMode
        val designSystem = DesignSystem.entries.getOrNull(bootstrapPrefs.getInt("designSystem", default.designSystem.ordinal)) ?: default.designSystem
        val colorStyle = ColorStyle.entries.getOrNull(bootstrapPrefs.getInt("colorStyle", default.colorStyle.ordinal)) ?: default.colorStyle
        val amoledMode = bootstrapPrefs.getBoolean("amoledMode", default.amoledMode)
        val swipeAnywhere = bootstrapPrefs.getBoolean("swipeAnywhereForBack", default.swipeAnywhereForBack)
        val highestRefresh = bootstrapPrefs.getBoolean("useHighestRefreshRate", default.useHighestRefreshRate)
        return default.copy(
            nightMode = nightMode,
            designSystem = designSystem,
            colorStyle = colorStyle,
            amoledMode = amoledMode,
            swipeAnywhereForBack = swipeAnywhere,
            useHighestRefreshRate = highestRefresh
        )
    }

    private fun loadBootstrapState(): AppStateEntity {
        val default = AppStateEntity()
        if (!bootstrapPrefs.contains("hasCompletedOnboarding")) return default
        return default.copy(
            hasCompletedOnboarding = bootstrapPrefs.getBoolean("hasCompletedOnboarding", default.hasCompletedOnboarding),
            lastVersionShown = bootstrapPrefs.getString("lastVersionShown", default.lastVersionShown)
        )
    }

    private fun saveBootstrapSettings(s: AppSettingsEntity) {
        bootstrapPrefs.edit()
            .putInt("nightMode", s.nightMode.ordinal)
            .putInt("designSystem", s.designSystem.ordinal)
            .putInt("colorStyle", s.colorStyle.ordinal)
            .putBoolean("amoledMode", s.amoledMode)
            .putBoolean("swipeAnywhereForBack", s.swipeAnywhereForBack)
            .putBoolean("useHighestRefreshRate", s.useHighestRefreshRate)
            .apply()
    }

    private fun saveBootstrapState(st: AppStateEntity) {
        bootstrapPrefs.edit()
            .putBoolean("hasCompletedOnboarding", st.hasCompletedOnboarding)
            .putString("lastVersionShown", st.lastVersionShown)
            .apply()
    }

    fun updateSettings(
        transform: (AppSettingsEntity) -> AppSettingsEntity
    ): Job = scope.launch {
        initialized.await()
        settingsMutex.withLock {
            val newSettings = transform(_settings.value)
            _settings.value = newSettings
            saveBootstrapSettings(newSettings)
            settingsDao.upsert(newSettings)
        }
    }

    fun updateState(
        transform: (AppStateEntity) -> AppStateEntity
    ) {
        scope.launch {
            initialized.await()
            stateMutex.withLock {
                val newState = transform(_state.value)
                _state.value = newState
                saveBootstrapState(newState)
                stateDao.upsert(newState)
            }
        }
    }

    /** Returns once the defaults are saved. */
    suspend fun resetAppSettings() {
        updateSettings { AppSettingsEntity() }.join()
    }
}
