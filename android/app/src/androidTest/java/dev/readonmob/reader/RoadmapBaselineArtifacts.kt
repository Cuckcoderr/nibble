package dev.readonmob.reader

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Helper for capturing live PNG screenshots, AccessibilityNodeInfo XML trees, and structured
 * JSON evidence during stage 0.1 baseline runs.
 */
internal class RoadmapBaselineArtifacts(
    private val instrumentation: Instrumentation,
    val outputDir: File,
) {
    private val capturedScreens = mutableListOf<String>()

    init {
        outputDir.mkdirs()
        try {
            val info = instrumentation.uiAutomation.serviceInfo
            if (info != null) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                instrumentation.uiAutomation.serviceInfo = info
            }
        } catch (_: Exception) {
            // Best-effort flag enablement across API levels.
        }
    }

    fun capture(name: String, settleMs: Long = 900L) {
        SystemClock.sleep(settleMs)
        try {
            instrumentation.uiAutomation.waitForIdle(250L, 4_000L)
        } catch (_: Exception) {
            // Proceed even if an ongoing cursor blink keeps the window active.
        }
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        if (bitmap != null) {
            try {
                File(outputDir, "$name.png").outputStream().use { out ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                }
            } finally {
                bitmap.recycle()
            }
        }
        val xml = dumpAccessibilityXml()
        File(outputDir, "$name.xml").writeText(xml, Charsets.UTF_8)
        capturedScreens.add(name)
    }

    fun collectEnvironmentMetadata(): JSONObject {
        val context = instrumentation.targetContext
        val dm = context.resources.displayMetrics
        val pkgInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val fontScale = try {
            Settings.System.getFloat(context.contentResolver, Settings.System.FONT_SCALE, 1.0f)
        } catch (_: Exception) {
            context.resources.configuration.fontScale
        }
        return JSONObject().apply {
            put("deviceModel", Build.MODEL)
            put("manufacturer", Build.MANUFACTURER)
            put("product", Build.PRODUCT)
            put("androidRelease", Build.VERSION.RELEASE)
            put("sdkInt", Build.VERSION.SDK_INT)
            put("screenWidthPx", dm.widthPixels)
            put("screenHeightPx", dm.heightPixels)
            put("densityDpi", dm.densityDpi)
            put("density", dm.density.toDouble())
            put("smallestWidthDp", context.resources.configuration.smallestScreenWidthDp)
            put("fontScale", fontScale.toDouble())
            put("appPackage", context.packageName)
            put("appVersionName", pkgInfo.versionName ?: "")
            put("appVersionCode", pkgInfo.longVersionCode)
        }
    }

    fun writeEvidenceJson(report: JSONObject) {
        report.put("capturedScreens", JSONArray(capturedScreens))
        File(outputDir, "baseline-evidence.json").writeText(report.toString(2), Charsets.UTF_8)
    }

    private fun dumpAccessibilityXml(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<hierarchy>\n")
        val windows = instrumentation.uiAutomation.windows
        var dumpedAny = false
        for (window in windows) {
            if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION ||
                window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
            ) {
                val root = window.root ?: continue
                root.refresh()
                appendNode(sb, root, depth = 1)
                dumpedAny = true
            }
        }
        if (!dumpedAny) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            if (root != null) {
                root.refresh()
                appendNode(sb, root, depth = 1)
            }
        }
        sb.append("</hierarchy>\n")
        return sb.toString()
    }

    private fun appendNode(sb: StringBuilder, node: AccessibilityNodeInfo, depth: Int) {
        val indent = "  ".repeat(depth)
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val isHeading = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) node.isHeading else false
        sb.append(indent).append("<node")
        sb.append(" class=\"").append(escapeXml(node.className?.toString().orEmpty())).append("\"")
        sb.append(" package=\"").append(escapeXml(node.packageName?.toString().orEmpty())).append("\"")
        sb.append(" text=\"").append(escapeXml(node.text?.toString().orEmpty())).append("\"")
        sb.append(" content-desc=\"").append(escapeXml(node.contentDescription?.toString().orEmpty())).append("\"")
        sb.append(" clickable=\"").append(node.isClickable).append("\"")
        sb.append(" enabled=\"").append(node.isEnabled).append("\"")
        sb.append(" focusable=\"").append(node.isFocusable).append("\"")
        sb.append(" focused=\"").append(node.isFocused).append("\"")
        sb.append(" selected=\"").append(node.isSelected).append("\"")
        sb.append(" checkable=\"").append(node.isCheckable).append("\"")
        val checkedValue = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            node.checked == AccessibilityNodeInfo.CHECKED_STATE_TRUE
        } else {
            @Suppress("DEPRECATION")
            node.isChecked
        }
        sb.append(" checked=\"").append(checkedValue).append("\"")
        sb.append(" heading=\"").append(isHeading).append("\"")
        sb.append(" bounds=\"[").append(bounds.left).append(",").append(bounds.top)
            .append("][").append(bounds.right).append(",").append(bounds.bottom).append("]\"")

        val childCount = node.childCount
        if (childCount == 0) {
            sb.append(" />\n")
            return
        }
        sb.append(">\n")
        for (i in 0 until childCount) {
            val child = node.getChild(i) ?: continue
            appendNode(sb, child, depth + 1)
        }
        sb.append(indent).append("</node>\n")
    }

    private fun escapeXml(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                '\n' -> append("&#10;")
                '\r' -> append("&#13;")
                else -> append(ch)
            }
        }
    }
}
