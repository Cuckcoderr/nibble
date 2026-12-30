package dev.readonmob.reader

import androidx.compose.ui.graphics.toArgb
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Fast JVM contract tests for the provisional Android launcher, splash, and empty Library XML resources.
 * Keeps manifest launch references, API 24-37.1 qualifiers, Paper/Dark colors, and vector hygiene aligned.
 */
class LaunchAppearanceResourcesJvmTest {
    private val appDir: File = findAppDir()
    private val mainDir: File = File(appDir, "src/main")
    private val resDir: File = File(mainDir, "res")
    private val manifestFile: File = File(mainDir, "AndroidManifest.xml")

    @Test
    fun manifestDeclaresLauncherIconsAndLaunchThemeWithoutCustomSplashActivity() {
        val doc = parseXml(manifestFile)
        val app = firstChildElement(doc.documentElement, "application")
            ?: error("Missing <application> in AndroidManifest.xml")
        assertEquals("@mipmap/rom_ic_launcher", app.getAttributeNS(ANDROID_NS, "icon"))
        assertEquals("@mipmap/rom_ic_launcher_round", app.getAttributeNS(ANDROID_NS, "roundIcon"))
        assertEquals("@style/Theme.ReadOnMob", app.getAttributeNS(ANDROID_NS, "theme"))

        val launcherActivities = childElements(app, "activity").filter(::isLauncherActivity)
        assertEquals("Keep a single launcher activity with no custom timed splash screen", 1, launcherActivities.size)
        val mainActivity = launcherActivities.single()
        assertEquals(".MainActivity", mainActivity.getAttributeNS(ANDROID_NS, "name"))
        assertEquals("@style/Theme.ReadOnMob.Launch", mainActivity.getAttributeNS(ANDROID_NS, "theme"))
    }

    private fun isLauncherActivity(activity: Element): Boolean =
        childElements(activity, "intent-filter").any { filter ->
            val hasMain = childElements(filter, "action")
                .any { it.getAttributeNS(ANDROID_NS, "name") == "android.intent.action.MAIN" }
            val hasLauncher = childElements(filter, "category")
                .any { it.getAttributeNS(ANDROID_NS, "name") == "android.intent.category.LAUNCHER" }
            hasMain && hasLauncher
        }

    @Test
    fun adaptiveAndLegacyLauncherIconsExistWithMonochromeAndSafeBounds() {
        val adaptiveNames = listOf("rom_ic_launcher.xml", "rom_ic_launcher_round.xml")
        for (fileName in adaptiveNames) {
            val adaptiveFile = File(resDir, "mipmap-anydpi-v26/$fileName")
            assertTrue("Missing adaptive launcher icon: ${adaptiveFile.path}", adaptiveFile.isFile)
            val root = parseXml(adaptiveFile).documentElement
            assertEquals("adaptive-icon", root.tagName)
            assertEquals(
                "@drawable/rom_ic_launcher_background",
                firstChildElement(root, "background")?.getAttributeNS(ANDROID_NS, "drawable"),
            )
            assertEquals(
                "@drawable/rom_ic_launcher_foreground",
                firstChildElement(root, "foreground")?.getAttributeNS(ANDROID_NS, "drawable"),
            )
            assertEquals(
                "@drawable/rom_ic_launcher_monochrome",
                firstChildElement(root, "monochrome")?.getAttributeNS(ANDROID_NS, "drawable"),
            )

            val legacyFile = File(resDir, "mipmap-anydpi/$fileName")
            assertTrue("Missing API 24-25 legacy launcher icon: ${legacyFile.path}", legacyFile.isFile)
            assertValidVectorDrawable(legacyFile)
        }

        for (name in listOf("rom_ic_launcher_background.xml", "rom_ic_launcher_foreground.xml", "rom_ic_launcher_monochrome.xml", "rom_splash_icon.xml")) {
            val drawableFile = File(resDir, "drawable/$name")
            assertTrue("Missing launcher/splash drawable: ${drawableFile.path}", drawableFile.isFile)
            assertValidVectorDrawable(drawableFile)
        }

        val monochromeRoot = parseXml(File(resDir, "drawable/rom_ic_launcher_monochrome.xml")).documentElement
        val framePath = monochromeRoot.getElementsByTagName("path").item(0) as Element
        assertEquals("evenOdd", framePath.getAttributeNS(ANDROID_NS, "fillType"))
        val subpaths = framePath.getAttributeNS(ANDROID_NS, "pathData")
            .split("Z")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        assertEquals("The bird in one color is its outline with the throat cut out", 2, subpaths.size)
        assertTrue("Android 13 colors the shape, so it must be opaque black", File(resDir, "values/rom_colors.xml").readText().contains("\"rom_icon_monochrome\">#000000"))
    }

    @Test
    fun launchThemesCoverApi24Through37WithoutNightShadowingVersionQualifiers() {
        val dayThemes = parseStyles(File(resDir, "values/rom_themes.xml"))
        val nightThemes = parseStyles(File(resDir, "values-night/rom_themes.xml"))
        val v27Themes = parseStyles(File(resDir, "values-v27/rom_themes.xml"))
        val v31Themes = parseStyles(File(resDir, "values-v31/rom_themes.xml"))

        assertEquals("@android:style/Theme.DeviceDefault.Light.NoActionBar", dayThemes["Base.Theme.ReadOnMob"]?.parent)
        assertEquals("@android:style/Theme.DeviceDefault.NoActionBar", nightThemes["Base.Theme.ReadOnMob"]?.parent)
        assertEquals("@drawable/rom_launch_background", dayThemes["Theme.ReadOnMob.Launch"]?.items?.get("android:windowBackground"))

        assertFalse(
            "values-night/rom_themes.xml must not redefine Theme.ReadOnMob or it will shadow values-v27 in dark mode",
            "Theme.ReadOnMob" in nightThemes,
        )
        assertFalse(
            "values-night/rom_themes.xml must not redefine Theme.ReadOnMob.Launch or it will shadow values-v31 in dark mode",
            "Theme.ReadOnMob.Launch" in nightThemes,
        )

        assertEquals(
            "@bool/rom_light_system_bars",
            v27Themes["Theme.ReadOnMob"]?.items?.get("android:windowLightNavigationBar"),
        )
        val v31LaunchItems = v31Themes["Theme.ReadOnMob.Launch"]?.items ?: emptyMap()
        assertEquals("@color/rom_launch_background", v31LaunchItems["android:windowBackground"])
        assertEquals("@color/rom_launch_background", v31LaunchItems["android:windowSplashScreenBackground"])
        assertEquals("@drawable/rom_splash_icon", v31LaunchItems["android:windowSplashScreenAnimatedIcon"])
        assertFalse(
            "Static splash icon should not set windowSplashScreenAnimationDuration",
            "android:windowSplashScreenAnimationDuration" in v31LaunchItems,
        )
        assertEquals("true", parseBools(File(resDir, "values/rom_themes.xml"))["rom_light_system_bars"])
        assertEquals("false", parseBools(File(resDir, "values-night/rom_themes.xml"))["rom_light_system_bars"])
    }

    @Test
    fun launchColorsMatchLightAndDarkDesignTokens() {
        val dayColors = parseColors(File(resDir, "values/rom_colors.xml"))
        val nightColors = parseColors(File(resDir, "values-night/rom_colors.xml"))

        val expectedLight = String.format(Locale.ROOT, "#%06X", ReaderTokens.Light.background.toArgb() and 0x00FFFFFF)
        val expectedDark = String.format(Locale.ROOT, "#%06X", ReaderTokens.Dark.background.toArgb() and 0x00FFFFFF)
        assertEquals(expectedLight, dayColors["rom_launch_background"]?.uppercase(Locale.ROOT))
        assertEquals(expectedDark, nightColors["rom_launch_background"]?.uppercase(Locale.ROOT))

        val requiredNightOverrides = dayColors.keys.filter {
            it == "rom_launch_background" || it.startsWith("rom_splash_")
        }
        for (colorKey in requiredNightOverrides) {
            assertTrue("Missing dark-mode override for $colorKey in values-night/rom_colors.xml", colorKey in nightColors)
        }
    }

    @Test
    fun allRomResourceReferencesResolveAcrossResTree() {
        val defined = collectDefinedResources()
        val filesToCheck = buildList {
            add(manifestFile)
            resDir.walkTopDown()
                .filter { it.isFile && it.extension == "xml" && it.name.startsWith("rom_") }
                .forEach { add(it) }
        }
        val refRegex = Regex("""^@(color|bool|style|string|drawable|mipmap|xml|font)/([A-Za-z0-9_.]+)$""")
        val missing = mutableListOf<String>()

        for (file in filesToCheck) {
            val doc = parseXml(file)
            val elements = doc.getElementsByTagName("*")
            for (i in 0 until elements.length) {
                val elem = elements.item(i) as Element
                val attrs = elem.attributes
                for (a in 0 until attrs.length) {
                    val value = attrs.item(a).nodeValue.trim()
                    val match = refRegex.matchEntire(value) ?: continue
                    val type = match.groupValues[1]
                    val name = match.groupValues[2]
                    if (name !in defined[type].orEmpty()) {
                        missing.add("${file.name}: $value")
                    }
                }
                if (elem.childNodes.length == 1) {
                    val value = elem.textContent.trim()
                    val match = refRegex.matchEntire(value)
                    if (match != null) {
                        val type = match.groupValues[1]
                        val name = match.groupValues[2]
                        if (name !in defined[type].orEmpty()) {
                            missing.add("${file.name}: $value")
                        }
                    }
                }
            }
        }
        assertTrue("Unresolved resource references:\n${missing.joinToString("\n")}", missing.isEmpty())
    }

    private fun assertValidVectorDrawable(file: File): Element {
        val root = parseXml(file).documentElement
        assertEquals("Expected <vector> in ${file.name}", "vector", root.tagName)
        val widthDp = root.getAttributeNS(ANDROID_NS, "width").removeSuffix("dp").toDouble()
        val heightDp = root.getAttributeNS(ANDROID_NS, "height").removeSuffix("dp").toDouble()
        assertTrue("${file.name} width ${widthDp}dp exceeds Lint 200dp limit", widthDp <= 200.0)
        assertTrue("${file.name} height ${heightDp}dp exceeds Lint 200dp limit", heightDp <= 200.0)
        val paths = root.getElementsByTagName("path")
        assertTrue("${file.name} should declare at least one <path>", paths.length > 0)
        for (i in 0 until paths.length) {
            val path = paths.item(i) as Element
            val pathData = path.getAttributeNS(ANDROID_NS, "pathData")
            assertTrue("${file.name} pathData exceeds Lint 800-char limit", pathData.length < 800)
        }
        return root
    }

    private fun collectDefinedResources(): Map<String, Set<String>> {
        val defined = mutableMapOf<String, MutableSet<String>>()
        for (file in resDir.walkTopDown().filter { it.isFile }) {
            val folder = file.parentFile?.name.orEmpty()
            val baseType = folder.substringBefore("-")
            when (baseType) {
                "drawable", "mipmap", "xml", "font" -> {
                    defined.getOrPut(baseType) { mutableSetOf() }.add(file.nameWithoutExtension)
                }
                "values" -> if (file.extension == "xml") {
                    val root = parseXml(file).documentElement
                    for (child in childElements(root)) {
                        val name = child.getAttribute("name")
                        if (name.isNotEmpty()) {
                            defined.getOrPut(child.tagName) { mutableSetOf() }.add(name)
                        }
                    }
                }
            }
        }
        return defined
    }

    private fun parseStyles(file: File): Map<String, StyleDef> {
        val root = parseXml(file).documentElement
        return childElements(root, "style").associate { styleElem ->
            val items = childElements(styleElem, "item").associate { itemElem ->
                itemElem.getAttribute("name") to itemElem.textContent.trim()
            }
            styleElem.getAttribute("name") to StyleDef(styleElem.getAttribute("parent"), items)
        }
    }

    private fun parseColors(file: File): Map<String, String> =
        childElements(parseXml(file).documentElement, "color").associate {
            it.getAttribute("name") to it.textContent.trim()
        }

    private fun parseBools(file: File): Map<String, String> =
        childElements(parseXml(file).documentElement, "bool").associate {
            it.getAttribute("name") to it.textContent.trim()
        }

    private fun parseXml(file: File): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file)

    private fun firstChildElement(parent: Element, tagName: String): Element? =
        childElements(parent, tagName).firstOrNull()

    private fun childElements(parent: Element, tagName: String? = null): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && (tagName == null || node.tagName == tagName)) {
                result.add(node)
            }
        }
        return result
    }

    private fun findAppDir(): File {
        val candidates = listOf(
            File(".").canonicalFile,
            File("app").canonicalFile,
            File("android/app").canonicalFile,
        )
        return candidates.firstOrNull { File(it, "src/main/AndroidManifest.xml").isFile }
            ?: error("Could not locate android/app directory from ${File(".").canonicalPath}")
    }

    private data class StyleDef(val parent: String, val items: Map<String, String>)

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
