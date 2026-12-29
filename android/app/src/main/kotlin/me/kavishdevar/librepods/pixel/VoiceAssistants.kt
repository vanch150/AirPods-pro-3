package me.kavishdevar.librepods.pixel

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import me.kavishdevar.librepods.services.LibrePodsAccessibilityService
import me.kavishdevar.librepods.services.bluetooth.HeadTrackerLink

/**
 * The assistants the app can open itself when the stem is held. The one of the phone is not among them: the AirPods ask
 * Android for it, and Google lets nobody else start its voice input.
 */
object VoiceAssistants {
    data class Assistant(val packageName: String, val name: String, val icon: Drawable)

    private const val TAG = "VoiceAssistants"
    private const val CHAT_GPT = "com.openai.chatgpt"
    private const val GEMINI = "com.google.android.apps.bard"
    private const val GOOGLE = "com.google.android.googlequicksearchbox"

    private val ACTIONS = listOf("android.intent.action.VOICE_ASSIST", Intent.ACTION_ASSIST)

    fun installed(context: Context): List<Assistant> {
        val packages = context.packageManager
        // Browsers offer themselves as assistants as well, but they only open a search field
        val browsers = packages.queryIntentActivities(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://")).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
        ).map { it.activityInfo.packageName }.toSet()
        // Gemini does not offer itself. Without the process of adb its app opens instead of the window over the screen
        val gemini = packages.getLaunchIntentForPackage(GEMINI)?.let { packages.queryIntentActivities(it, PackageManager.ResolveInfoFlags.of(0)) }.orEmpty()
        return (gemini + ACTIONS.flatMap { packages.queryIntentActivities(Intent(it), PackageManager.ResolveInfoFlags.of(0)) })
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName !in browsers }
            .map { Assistant(it.packageName, it.loadLabel(packages).toString(), it.loadIcon(packages)) }
            .sortedWith(compareBy({ it.packageName != GEMINI }, { it.packageName != GOOGLE }, { it.name.lowercase() }))
    }

    /** The one that was picked, or Gemini as long as nothing was. */
    fun chosen(context: Context, packageName: String?): Assistant? =
        installed(context).let { found -> found.find { it.packageName == packageName } ?: found.firstOrNull() }

    @Volatile
    private var windowOpened = false

    /** Holding the stem once more closes the window of Gemini. False when it is not there any longer. */
    fun closeWindow(): Boolean {
        val shown = windowOpened && LibrePodsAccessibilityService.currentForegroundPackage.value == GOOGLE
        windowOpened = false
        return shown && LibrePodsAccessibilityService.instance.value?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true
    }

    fun isGemini(assistant: Assistant) = assistant.packageName == GEMINI

    fun open(context: Context, packageName: String): Boolean {
        if (packageName == GEMINI && HeadTrackerLink.pressAssistantKey()) {
            Log.i(TAG, "Asked for the window of Gemini")
            windowOpened = true
            return true
        }
        val packages = context.packageManager
        val intents = buildList {
            // Its assistant window closes at once unless it is the assistant of the phone, this link starts a voice chat
            if (packageName == CHAT_GPT) add(Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/voice")))
            ACTIONS.forEach { add(Intent(it)) }
        }.map { it.setPackage(packageName) } + listOfNotNull(packages.getLaunchIntentForPackage(packageName))
        for (intent in intents) {
            if (intent.resolveActivity(packages) == null) continue
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Log.i(TAG, "Opened $packageName with ${intent.action}")
                return true
            } catch (e: Exception) {
                Log.w(TAG, "${intent.action} did not open: ${e.message}")
            }
        }
        Log.w(TAG, "$packageName cannot be opened")
        return false
    }
}
