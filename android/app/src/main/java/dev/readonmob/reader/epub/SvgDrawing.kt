package dev.readonmob.reader.epub

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Xml
import androidx.core.graphics.createBitmap
import com.caverock.androidsvg.SVG
import com.caverock.androidsvg.SVGParseException
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/*
 * Drawings (SVG). AndroidSVG draws them, but never sees the book's own file. [readDrawing] and [cleanDrawing] write a
 * new one from the elements and attributes allowed here, so links, outside files, fonts, entities and scripts do not
 * reach the library. The app registers no file resolver with it, so it cannot open anything by itself either.
 */

/** [markup] is what the library may draw. It is null, and the size 0, for a drawing that is refused. */
internal class Drawing(val width: Int, val height: Int, val markup: String?)

internal const val MAX_DRAWING_BYTES = 2 * 1024 * 1024
private const val MAX_ELEMENTS = 20_000
private const val MAX_DEPTH = 64

/** How many elements are drawn once every reference is followed. */
private const val MAX_DRAWN = 50_000

/** Each see-through group inside another takes a picture's worth of memory while it is drawn. */
private const val MAX_LAYERS = 8
private const val MAX_STYLE_CHARS = 64 * 1024
private const val MAX_SIDE = 100_000f
private const val MAX_SAVES = 400
private const val DRAW_NANOS = 3_000_000_000L

private val refused = Drawing(0, 0, null)

private val elementNames = listOf(
    "svg", "g", "defs", "symbol", "use", "switch", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon",
    "text", "tspan", "textPath", "linearGradient", "radialGradient", "stop", "clipPath", "mask", "marker", "pattern",
    "style", "view",
).associateBy { it.lowercase() }

/** The HTML parser makes every name small, and the library tells capitals apart. */
private val attributeNames = listOf(
    "viewBox", "preserveAspectRatio", "gradientUnits", "gradientTransform", "spreadMethod", "patternUnits",
    "patternContentUnits", "patternTransform", "clipPathUnits", "maskUnits", "maskContentUnits", "markerWidth",
    "markerHeight", "markerUnits", "refX", "refY", "pathLength", "textLength", "lengthAdjust", "startOffset",
    "requiredFeatures", "requiredExtensions", "systemLanguage", "requiredFormats", "requiredFonts",
).associateBy { it.lowercase() }

private val shapes = setOf("path", "rect", "circle", "ellipse", "line", "polyline", "polygon", "text", "use")
private val notDrawnAlone = setOf("defs", "symbol", "clippath", "mask", "marker", "pattern")
private val textHolders = setOf("text", "tspan", "textpath")

private val svgStart = Regex("<(?:svg:)?svg[\\s/>]")
private val plainName = Regex("[A-Za-z_][A-Za-z0-9_.-]*")
private val outsideUrl = Regex("url\\(\\s*(?![\\s'\"]*#)", RegexOption.IGNORE_CASE)
private val localUrl = Regex("url\\(\\s*['\"]?#([^)'\"\\s]+)", RegexOption.IGNORE_CASE)
private val layerWords = Regex("(?<![-\\w])(?:opacity|mask)\\s*:", RegexOption.IGNORE_CASE)

/** These would make a style sheet point at elements in ways that are not followed below. */
private val droppedStyles =
    Regex("(?<![-\\w])(?:clip-path|mask|marker(?:-start|-mid|-end)?|opacity)\\s*:[^;}]*", RegexOption.IGNORE_CASE)
private val length = Regex("\\s*(\\+?[0-9]*\\.?[0-9]+(?:[eE][+-]?[0-9]+)?)\\s*(px|pt|pc|in|cm|mm|em|ex)?\\s*")
private val unitPixels =
    mapOf("" to 1f, "px" to 1f, "pt" to 4f / 3f, "pc" to 16f, "in" to 96f, "cm" to 37.8f, "mm" to 3.78f, "em" to 16f, "ex" to 8f)

/** Null for a file that is not a drawing, or one with nothing to draw. */
internal fun readDrawing(bytes: ByteArray): Drawing? {
    val text = decodeXml(bytes)
    if (!svgStart.containsMatchIn(text)) return null
    // Entities are refused, because a few lines of them can grow without end.
    if (bytes.size > MAX_DRAWING_BYTES || text.contains("<!ENTITY")) return refused
    when (rootName(bytes)) {
        null -> return refused
        "svg" -> Unit
        else -> return null
    }
    val root = Jsoup.parse(text, "", Parser.xmlParser()).children().firstOrNull() ?: return refused
    return cleanDrawing(root)
}

/** [root] is an `svg` element, from a drawing file or from inside a chapter. Null when it has nothing to draw. */
internal fun cleanDrawing(root: Element): Drawing? {
    if (root.attr("style").replace(" ", "").contains("display:none")) return null
    val width = pixels(root.attr("width"))
    val height = pixels(root.attr("height"))
    // A size of nothing hides a drawing, as books do with their stores of icons.
    if (width == 0f || height == 0f) return null

    var count = 0
    val pending = ArrayDeque(listOf(root to 1))
    while (pending.isNotEmpty()) {
        val (element, depth) = pending.removeLast()
        if (++count > MAX_ELEMENTS || depth > MAX_DEPTH) return refused
        element.children().forEach { pending.addLast(it to depth + 1) }
    }

    val graph = Graph(root)
    if (!graph.drawsSomething(root)) return if (graph.holdsImage) refused else null
    if (!graph.isSafe(root)) return refused

    val box = root.attr("viewbox").ifEmpty { root.attr("viewBox") }.trim().split(Regex("[\\s,]+"))
        .mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite) }
        .takeIf { it.size == 4 && it[2] > 0f && it[3] > 0f }
    val shapeWidth = width ?: box?.let { if (height != null) height * it[2] / it[3] else it[2] } ?: return refused
    val shapeHeight = height ?: box?.let { if (width != null) width * it[3] / it[2] else it[3] } ?: return refused
    if (shapeWidth > MAX_SIDE || shapeHeight > MAX_SIDE) return refused

    val view = box?.joinToString(" ") ?: "0 0 $shapeWidth $shapeHeight"
    val markup = StringBuilder()
    markup.append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"")
    markup.append(" width=\"100%\" height=\"100%\" viewBox=\"").append(view).append('"')
    writeAttributes(root, markup, skip = setOf("width", "height", "viewbox", "x", "y"))
    markup.append('>')
    writeChildren(root, markup)
    markup.append("</svg>")
    return Drawing(shapeWidth.roundToInt().coerceAtLeast(1), shapeHeight.roundToInt().coerceAtLeast(1), markup.toString())
}

/**
 * The drawing at the largest size that fits [maxWidth] by [maxHeight]. Null when it takes too long or cannot be drawn.
 * Call it off the main thread.
 */
internal fun drawDrawing(
    drawing: Drawing,
    maxWidth: Int,
    maxHeight: Int,
    mostPixels: Long,
    longestEdge: Int,
): Bitmap? {
    val markup = drawing.markup ?: return null
    val fit = minOf(maxWidth.toFloat() / drawing.width, maxHeight.toFloat() / drawing.height)
    val scale = minOf(
        fit,
        sqrt(mostPixels.toFloat() / (drawing.width.toFloat() * drawing.height)),
        longestEdge.toFloat() / maxOf(drawing.width, drawing.height),
    )
    return try {
        SVG.setInternalEntitiesEnabled(false)
        val svg = SVG.getFromString(markup)
        val bitmap = createBitmap(
            (drawing.width * scale).toInt().coerceAtLeast(1),
            (drawing.height * scale).toInt().coerceAtLeast(1),
        )
        svg.renderToCanvas(LimitedCanvas(bitmap, System.nanoTime() + DRAW_NANOS))
        bitmap
    } catch (_: SVGParseException) {
        null
    } catch (_: RuntimeException) {
        null
    } catch (_: StackOverflowError) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}

private class TooMuchToDraw : RuntimeException()

/** The library saves the canvas before each element it draws, each tile of a pattern too, so this is where it stops. */
private class LimitedCanvas(bitmap: Bitmap, private val deadline: Long) : Canvas(bitmap) {
    override fun save(): Int {
        if (System.nanoTime() > deadline || saveCount > MAX_SAVES) throw TooMuchToDraw()
        return super.save()
    }
}

private fun Element.kind(): String = tagName().lowercase().removePrefix("svg:")

private fun Element.drawnChildren(): List<Element> = children().filter { it.kind() in elementNames || it.kind() == "a" }

/** The elements of a drawing and what they point at. */
private class Graph(root: Element) {
    private val ids = HashMap<String, Element>()
    var holdsImage = false
        private set

    init {
        root.getAllElements().forEach { element ->
            if (element.kind() == "image") holdsImage = true
            val id = element.attr("id")
            if (id.isNotEmpty()) ids.putIfAbsent(id, element)
        }
    }

    fun drawsSomething(element: Element): Boolean = element.drawnChildren().any {
        it.kind() in shapes || (it.kind() !in notDrawnAlone && drawsSomething(it))
    }

    private class Cost(val drawn: Int, val layers: Int)

    private val costs = HashMap<Element, Cost>()
    private val open = HashSet<Element>()

    /** False for a drawing that points at itself, or that grows too large when its references are followed. */
    fun isSafe(root: Element): Boolean = cost(root) != null

    private fun cost(element: Element): Cost? {
        costs[element]?.let { return it }
        if (open.size > 2 * MAX_DEPTH || !open.add(element)) return null
        var drawn = 1
        var layers = 0
        for (next in element.drawnChildren() + references(element)) {
            val cost = cost(next) ?: return null
            drawn += cost.drawn
            layers = maxOf(layers, cost.layers)
            if (drawn > MAX_DRAWN) return null
        }
        val seeThrough = element.hasAttr("opacity") || element.hasAttr("mask") ||
            layerWords.containsMatchIn(element.attr("style"))
        if (seeThrough) layers++
        if (layers > MAX_LAYERS) return null
        open.remove(element)
        return Cost(drawn, layers).also { costs[element] = it }
    }

    private fun references(element: Element): List<Element> = element.attributes().flatMap { attribute ->
        val value = attribute.value
        if (attribute.key.lowercase().removePrefix("xlink:") == "href") {
            listOfNotNull(ids[value.trim().removePrefix("#")].takeIf { value.trim().startsWith("#") })
        } else {
            localUrl.findAll(value).mapNotNull { ids[it.groupValues[1]] }.toList()
        }
    }
}

private fun writeChildren(element: Element, out: StringBuilder) {
    val holdsText = element.kind() in textHolders
    for (node in element.childNodes()) {
        when {
            node is TextNode && holdsText -> out.appendEscaped(node.wholeText)
            node is Element -> writeElement(node, out)
        }
    }
}

private fun writeElement(element: Element, out: StringBuilder) {
    // A link is only a group here.
    val name = if (element.kind() == "a") "g" else elementNames[element.kind()] ?: return
    var css: String? = null
    if (name == "style") css = cleanStyle(element) ?: return
    out.append('<').append(name)
    writeAttributes(element, out)
    out.append('>')
    if (css != null) out.appendEscaped(css) else writeChildren(element, out)
    out.append("</").append(name).append('>')
}

private fun writeAttributes(element: Element, out: StringBuilder, skip: Set<String> = emptySet()) {
    var linked = false
    for (attribute in element.attributes()) {
        val key = attribute.key.lowercase()
        if (key in skip || key.startsWith("on") || key.startsWith("xmlns")) continue
        val value = attribute.value
        val name = when {
            key == "href" || key == "xlink:href" -> {
                if (linked || !value.trim().startsWith("#")) continue
                linked = true
                "xlink:href"
            }
            key == "xml:space" -> key
            plainName.matches(attribute.key) -> attributeNames[key] ?: attribute.key
            else -> continue
        }
        // A backslash can hide an address from the check before it.
        if (outsideUrl.containsMatchIn(value) || (key == "style" && '\\' in value)) continue
        out.append(' ').append(name).append("=\"")
        out.appendEscaped(value)
        out.append('"')
    }
}

/** A style sheet of the drawing itself. Null for one that reaches outside it, or could. */
private fun cleanStyle(element: Element): String? {
    val css = element.childNodes().joinToString("") {
        when (it) {
            is TextNode -> it.wholeText
            is DataNode -> it.wholeData
            else -> ""
        }
    }
    if (css.length > MAX_STYLE_CHARS || '@' in css || '\\' in css || outsideUrl.containsMatchIn(css)) return null
    return droppedStyles.replace(css, "")
}

private fun StringBuilder.appendEscaped(text: String) {
    for (letter in text) {
        when {
            letter == '&' -> append("&amp;")
            letter == '<' -> append("&lt;")
            letter == '>' -> append("&gt;")
            letter == '"' -> append("&quot;")
            letter < ' ' && letter != '\t' && letter != '\n' && letter != '\r' -> Unit
            else -> append(letter)
        }
    }
}

private fun pixels(value: String): Float? {
    val match = length.matchEntire(value) ?: return null
    val number = match.groupValues[1].toFloat() * unitPixels.getValue(match.groupValues[2])
    return number.takeIf { it.isFinite() }
}

private fun decodeXml(bytes: ByteArray): String {
    fun at(index: Int) = bytes.getOrNull(index)?.toInt()?.and(0xFF)
    val charset = when {
        at(0) == 0xFF && at(1) == 0xFE || at(1) == 0 -> Charsets.UTF_16LE
        at(0) == 0xFE && at(1) == 0xFF || at(0) == 0 -> Charsets.UTF_16BE
        else -> Charsets.UTF_8
    }
    return String(bytes, charset).removePrefix("\uFEFF")
}

/** The name of the first element, once the whole file has read as XML. Null when it is damaged or too large. */
private fun rootName(bytes: ByteArray): String? = try {
    val parser = Xml.newPullParser()
    // Nothing that a document type declares is read.
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    parser.setInput(ByteArrayInputStream(bytes), null)
    var root: String? = null
    var count = 0
    var depth = 0
    var event = parser.next()
    while (event != XmlPullParser.END_DOCUMENT && count <= MAX_ELEMENTS && depth <= MAX_DEPTH) {
        if (event == XmlPullParser.START_TAG) {
            count++
            depth++
            if (root == null) root = parser.name.removePrefix("svg:")
        } else if (event == XmlPullParser.END_TAG) {
            depth--
        }
        event = parser.next()
    }
    // A file cut off inside an element can end without a word from the parser.
    root.takeIf { event == XmlPullParser.END_DOCUMENT && depth == 0 }
} catch (_: XmlPullParserException) {
    null
} catch (_: IOException) {
    null
} catch (_: RuntimeException) {
    null
}
