package me.kavishdevar.librepods.presentation.activities

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import me.kavishdevar.librepods.presentation.panel.QuickPanelDialog
import me.kavishdevar.librepods.services.LibrePodsService

/** An invisible activity that shows the [QuickPanelDialog] for widgets, the notification and shortcuts. */
class QuickSettingsDialogActivity : ComponentActivity() {

    private var panel: QuickPanelDialog? = null
    private var isServiceBound = false
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {}
        override fun onServiceDisconnected(name: ComponentName?) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        panel = QuickPanelDialog(this) { startActivity(it) }.apply {
            setOnDismissListener {
                // The panel is still on its way down and goes away together with its activity
                this@QuickSettingsDialogActivity.window.decorView.postDelayed(::finishAndRemoveTask, PANEL_EXIT_MS)
            }
            show()
        }
    }

    override fun onStart() {
        super.onStart()
        val hasBtConnect = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (hasBtConnect && !isServiceBound) {
            val serviceIntent = Intent(this, LibrePodsService::class.java)
            try {
                startForegroundService(serviceIntent)
            } catch (_: Exception) {
                // Bind below will still attach if FGS start isn't needed
            }
            isServiceBound = bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onStop() {
        if (isServiceBound) {
            try {
                unbindService(serviceConnection)
            } catch (_: Exception) {}
            isServiceBound = false
        }
        super.onStop()
        // Left with a gesture it would stay among the recent apps as a black card
        if (!isChangingConfigurations) finishAndRemoveTask()
    }

    override fun onDestroy() {
        panel?.setOnDismissListener(null)
        panel?.dismiss()
        panel = null
        super.onDestroy()
    }

    private companion object {
        /** A little longer than the animation in res/anim/panel_out.xml */
        const val PANEL_EXIT_MS = 260L
    }
}
