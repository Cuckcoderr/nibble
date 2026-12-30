package dev.readonmob.reader.lookup

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build

internal sealed interface AiTarget {
    val label: String
    data class DeviceAssistant(override val label: String) : AiTarget
    data class InstalledApp(val packageName: String, val activityName: String, override val label: String) : AiTarget
}

internal class AskAiHandoff(
    private val context: Context,
    private val preferences: SharedPreferences,
) {
    fun savedTarget(): AiTarget? = when (preferences.getString(KEY_MODE, null)) {
        MODE_ASSISTANT -> AiTarget.DeviceAssistant(preferences.getString(KEY_LABEL, DEFAULT_ASSISTANT_LABEL) ?: DEFAULT_ASSISTANT_LABEL)
        MODE_APP -> {
            val pkg = preferences.getString(KEY_PACKAGE, null) ?: return null
            val act = preferences.getString(KEY_ACTIVITY, null) ?: return null
            AiTarget.InstalledApp(pkg, act, preferences.getString(KEY_LABEL, pkg) ?: pkg)
        }
        else -> null
    }

    fun saveTarget(target: AiTarget) {
        preferences.edit().apply {
            when (target) {
                is AiTarget.DeviceAssistant -> putString(KEY_MODE, MODE_ASSISTANT).remove(KEY_PACKAGE).remove(KEY_ACTIVITY).putString(KEY_LABEL, target.label)
                is AiTarget.InstalledApp -> putString(KEY_MODE, MODE_APP).putString(KEY_PACKAGE, target.packageName).putString(KEY_ACTIVITY, target.activityName).putString(KEY_LABEL, target.label)
            }
        }.apply()
    }

    fun clearTarget() {
        preferences.edit().remove(KEY_MODE).remove(KEY_PACKAGE).remove(KEY_ACTIVITY).remove(KEY_LABEL).apply()
    }

    /** The apps that Android named last, so a page can show them at once while they are read again. Null before the first time. */
    @Volatile
    var lastTargets: List<AiTarget>? = null
        private set

    /** Asks Android for every app that takes text. This takes many milliseconds, so a page does it away from the main thread. */
    fun availableTargets(assistantLabel: String = DEFAULT_ASSISTANT_LABEL): List<AiTarget> = buildList {
        val pm = context.packageManager
        if (resolveIntent(pm, Intent(Intent.ACTION_ASSIST)).isNotEmpty()) add(AiTarget.DeviceAssistant(assistantLabel))
        val seen = HashSet<String>()
        resolveIntent(pm, Intent(Intent.ACTION_SEND).apply { type = "text/plain" }).forEach { info ->
            val act = info.activityInfo ?: return@forEach
            val pkg = act.packageName ?: return@forEach
            val name = act.name ?: return@forEach
            if (pkg != context.packageName && seen.add("$pkg/$name")) {
                add(AiTarget.InstalledApp(pkg, name, info.loadLabel(pm).toString().trim().ifEmpty { pkg }))
            }
        }
    }.also { lastTargets = it }

    fun isAvailable(target: AiTarget): Boolean = resolveIntent(context.packageManager, buildIntent(target, "test")).isNotEmpty()

    fun launch(target: AiTarget, selectedText: String): Boolean {
        val text = selectedText.trim()
        if (text.isEmpty() || !isAvailable(target)) return false
        return runCatching { context.startActivity(buildIntent(target, text)); true }.getOrDefault(false)
    }

    internal fun buildIntent(target: AiTarget, selectedText: String): Intent = when (target) {
        is AiTarget.DeviceAssistant -> Intent(Intent.ACTION_ASSIST).apply {
            putExtra(Intent.EXTRA_TEXT, selectedText)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        is AiTarget.InstalledApp -> Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            component = ComponentName(target.packageName, target.activityName)
            putExtra(Intent.EXTRA_TEXT, selectedText)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun resolveIntent(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

    private companion object {
        const val KEY_MODE = "ai_target_mode"
        const val KEY_PACKAGE = "ai_target_package"
        const val KEY_ACTIVITY = "ai_target_activity"
        const val KEY_LABEL = "ai_target_label"
        const val MODE_ASSISTANT = "assistant"
        const val MODE_APP = "app"
        const val DEFAULT_ASSISTANT_LABEL = "Device assistant"
    }
}
