package me.kavishdevar.librepods.presentation.overlays

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.view.WindowMetrics
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import me.kavishdevar.librepods.data.app.Design
import me.kavishdevar.librepods.data.app.NightTheme
import me.kavishdevar.librepods.database.app.AppSettingsEntity
import me.kavishdevar.librepods.presentation.design.LibrePodsTheme

/**
 * A window with Compose content over other apps. The accessibility service may put it above the status bar as well,
 * without the service it needs the permission to draw over other apps. Can be called from any thread.
 */
abstract class PopupWindow(private var context: Context, settings: AppSettingsEntity) {
    protected var settings by mutableStateOf(settings)
        private set

    private val main = Handler(Looper.getMainLooper())
    private var view: ComposeView? = null
    private var owner: PopupLifecycleOwner? = null
    private val hide = Runnable { onTimeout() }

    /** Black windows look the same by day and by night. */
    protected open val alwaysDark = false

    protected val metrics: WindowMetrics
        get() = context.getSystemService(WindowManager::class.java).currentWindowMetrics

    protected val density: Float
        get() = context.resources.displayMetrics.density

    val isVisible: Boolean
        get() = view != null

    val canShow: Boolean
        get() = context is AccessibilityService || Settings.canDrawOverlays(context)

    protected abstract fun place(params: WindowManager.LayoutParams)

    @Composable
    protected abstract fun Content()

    protected abstract fun onTimeout()

    protected fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** The accessibility service came or went: the window moves to the one that is there. */
    fun updateContext(newContext: Context) = onMain {
        val wasVisible = isVisible
        remove()
        context = newContext
        if (wasVisible) add()
    }

    fun updateSettings(newSettings: AppSettingsEntity) = onMain { settings = newSettings }

    protected fun closeAfter(ms: Long?) {
        main.removeCallbacks(hide)
        if (ms != null) main.postDelayed(hide, ms)
    }

    protected fun add(): Boolean {
        if (view != null) return true
        if (!canShow) return false
        val newOwner = PopupLifecycleOwner()
        val newView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setViewTreeLifecycleOwner(newOwner)
            setViewTreeSavedStateRegistryOwner(newOwner)
            setViewTreeViewModelStoreOwner(newOwner)
            setContent { Themed() }
        }
        newOwner.start()
        return try {
            context.getSystemService(WindowManager::class.java).addView(newView, params())
            view = newView
            owner = newOwner
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the window: $e")
            newOwner.stop()
            false
        }
    }

    protected fun relayout() {
        view?.let { context.getSystemService(WindowManager::class.java).updateViewLayout(it, params()) }
    }

    protected fun remove() {
        main.removeCallbacks(hide)
        view?.let {
            try {
                context.getSystemService(WindowManager::class.java).removeViewImmediate(it)
            } catch (e: Exception) {
                Log.w(TAG, "The window is gone already: $e")
            }
        }
        owner?.stop()
        view = null
        owner = null
    }

    private fun params() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        if (context is AccessibilityService) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setFitInsetsTypes(0)
        place(this)
    }

    @Composable
    private fun Themed() {
        val current = settings
        LibrePodsTheme(
            design = Design(
                system = current.designSystem,
                iconStyle = current.iconStyle,
                colorStyle = current.colorStyle,
                paletteStyle = current.paletteStyle,
                overrideMaterialColor = current.overrideMaterialColor,
                contrastLevel = current.contrastLevel,
                amoledMode = current.amoledMode
            ),
            accessibilitySettings = current.accessibilitySettings,
            fontSettings = current.fontSettings,
            darkTheme = alwaysDark || when (current.nightMode) {
                NightTheme.Dark -> true
                NightTheme.Light -> false
                NightTheme.System -> isSystemInDarkTheme()
            }
        ) { Content() }
    }

    private companion object {
        const val TAG = "PopupWindow"
    }
}

private class PopupLifecycleOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle
        field = LifecycleRegistry(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    fun start() {
        savedState.performRestore(null)
        lifecycle.currentState = Lifecycle.State.RESUMED
    }

    fun stop() {
        lifecycle.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}
