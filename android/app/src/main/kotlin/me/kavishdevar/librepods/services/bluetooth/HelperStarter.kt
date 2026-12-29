package me.kavishdevar.librepods.services.bluetooth

import android.os.Binder
import android.os.Parcel
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Runs in a process of Shizuku, which has the rights of adb, and only starts the helper there. */
internal class HelperStarter : Binder() {
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        when (code) {
            RUN -> {
                val done = run(data.readString().orEmpty())
                reply?.writeInt(if (done) 1 else 0)
            }
            DESTROY -> exitProcess(0)
            else -> return super.onTransact(code, data, reply, flags)
        }
        return true
    }

    private fun run(script: String): Boolean {
        val nothing = File("/dev/null")
        val process = ProcessBuilder("sh", "-c", script)
            .redirectInput(nothing).redirectErrorStream(true).redirectOutput(nothing).start()
        if (process.waitFor(TIMEOUT_S, TimeUnit.SECONDS)) return process.exitValue() == 0
        process.destroy()
        return false
    }

    companion object {
        const val RUN = FIRST_CALL_TRANSACTION

        /** Sent by Shizuku when the service is no longer needed. */
        private const val DESTROY = 16777115
        private const val TIMEOUT_S = 20L
    }
}
