package me.kavishdevar.librepods.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.database.widget.WidgetConfigDao
import me.kavishdevar.librepods.database.widget.WidgetConfigEntity

class WidgetConfigRepository(
    private val widgetConfigDao: WidgetConfigDao
) {
    private val _widgetConfigs = MutableStateFlow<List<WidgetConfigEntity>>(emptyList())
    val widgetConfigs: StateFlow<List<WidgetConfigEntity>> = _widgetConfigs.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val loading = scope.launch {
        val saved = widgetConfigDao.getAll()
        // Anything changed while this was loading is newer
        _widgetConfigs.update { current ->
            current + saved.filter { old -> current.none { it.appWidgetId == old.appWidgetId } }
        }
    }

    /** The AirPods chosen for a widget, also right after the process has started. */
    suspend fun macFor(appWidgetId: Int): MacAddress? {
        loading.join()
        return _widgetConfigs.value.find { it.appWidgetId == appWidgetId }?.macAddress
    }

    fun deleteWidgetConfigs(appWidgetIds: List<Int>) {
        scope.launch {
            loading.join()
            _widgetConfigs.update { configs -> configs.filterNot { it.appWidgetId in appWidgetIds } }
            widgetConfigDao.delete(appWidgetIds)
        }
    }

    fun setWidgetConfig(widgetConfig: WidgetConfigEntity) {
        _widgetConfigs.update { configs ->
            configs.filterNot { it.appWidgetId == widgetConfig.appWidgetId } + widgetConfig
        }

        scope.launch {
            widgetConfigDao.upsert(widgetConfig)
        }
    }
}
