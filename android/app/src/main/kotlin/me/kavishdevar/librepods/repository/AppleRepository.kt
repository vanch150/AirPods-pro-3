package me.kavishdevar.librepods.repository

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.data.apple.AppleCache
import me.kavishdevar.librepods.database.apple.AppleDao
import me.kavishdevar.librepods.database.apple.AppleEntity
import me.kavishdevar.librepods.core.devices.AppleMetadata
import me.kavishdevar.librepods.core.devices.AppleSettings
import me.kavishdevar.librepods.core.devices.AppleState

class AppleRepository(
    private val dao: AppleDao,
) {
    // Settings, metadata and cache share one row that is read, changed and written back. Saved at the
    // same time, the later write used to bring back the old settings.
    private val writeMutex = Mutex()

    suspend fun load(macAddress: MacAddress): AppleEntity? {
        val entity = dao.get(macAddress)
        return entity
    }

    suspend fun saveSettings(macAddress: MacAddress, settings: AppleSettings) {
        writeMutex.withLock { dao.updateSettings(macAddress, settings) }
    }

    suspend fun saveMetadata(macAddress: MacAddress, metadata: AppleMetadata) {
        writeMutex.withLock { dao.updateMetadata(macAddress, metadata) }
    }

    suspend fun saveCache(macAddress: MacAddress, cache: AppleCache) {
        writeMutex.withLock { dao.saveCache(macAddress, cache) }
    }

    suspend fun saveCacheFromState(macAddress: MacAddress, state: AppleState) {
        val cache = try {
            AppleCache(
                capabilities = state.capabilities,
                magicKeys = state.magicKeys,
                controlStates = state.controlStates,
            )
        } catch (e: Exception) {
            return
        }

        saveCache(macAddress, cache)
    }
}
