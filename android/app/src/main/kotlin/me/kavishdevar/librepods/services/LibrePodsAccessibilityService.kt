/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package me.kavishdevar.librepods.services

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import kotlinx.coroutines.flow.MutableStateFlow
import me.kavishdevar.librepods.services.qs.TileRefresher

@SuppressLint("AccessibilityPolicy")
class LibrePodsAccessibilityService: AccessibilityService() {
    companion object {
        val instance = MutableStateFlow(null as LibrePodsAccessibilityService?)

        val currentForegroundPackage = MutableStateFlow<String?>(null)

        private const val SYSTEM_UI = "com.android.systemui"

        private val ignoredSystemPackages = setOf(
            SYSTEM_UI,
            "com.google.android.inputmethod.latin",
            "com.android.permissioncontroller"
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                val packageName = event.packageName?.toString() ?: return
                if (packageName == SYSTEM_UI) TileRefresher.onShadeOpened() else TileRefresher.onShadeClosed()

                if (packageName != currentForegroundPackage.value &&
                    packageName !in ignoredSystemPackages &&
                    !isKeyboard(packageName)
                ) {
                    currentForegroundPackage.value = packageName
                }
            }
        } catch (e: Exception) {
            Log.e("OptionalAccessibility", "Error handling accessibility event", e)
        }
    }

    @Volatile
    private var cachedKeyboardPackages: Set<String> = emptySet()
    @Volatile
    private var cachedKeyboardPackagesAtMs: Long = 0L

    // A keyboard popping up is not an app switch, whichever keyboard is installed.
    // Cached briefly to avoid synchronous Binder IPC on every window state change.
    private fun isKeyboard(packageName: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (cachedKeyboardPackagesAtMs == 0L || now - cachedKeyboardPackagesAtMs > 60_000L) {
            cachedKeyboardPackages = try {
                getSystemService(InputMethodManager::class.java)
                    ?.enabledInputMethodList
                    ?.mapTo(HashSet()) { it.packageName }
                    ?: emptySet()
            } catch (_: Exception) {
                emptySet()
            }
            cachedKeyboardPackagesAtMs = now
        }
        return packageName in cachedKeyboardPackages
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance.value = null
        currentForegroundPackage.value = null
        TileRefresher.onShadeClosed()
        return super.onUnbind(intent)
    }
}
