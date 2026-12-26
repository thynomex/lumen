package com.lumen.audio.data.lyrics

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.ArrayDeque
import kotlin.math.roundToLong

object TtmlParser {
    private const val MAX_LENGTH = 1_048_576
    private val xmlMarker = Regex("<\\s*(?:[\\w.-]+:)?(?:tt|p|span|body)(?:\\s|/?>|$)", RegexOption.IGNORE_CASE)
    private val tags = Regex("<(/?)([\\w:.-]+)([^<>]*?)(/?)>")
    private val attributes = Regex("([\\w:.-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>]+))")
    private val entities = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);")
    private val bareAmpersand = Regex("&(?!(?:#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);)")
    private val whitespace = Regex("[\\t\\n\\r ]+")
    private val markup = Regex("<[^>]*(?:>|$)")
    private val declarations = Regex("<!DOCTYPE[\\s\\S]*?(?:\\]>|>)|<!ENTITY[^>]*>", RegexOption.IGNORE_CASE)

    @JvmStatic fun isTtml(raw: String): Boolean = xmlMarker.containsMatchIn(raw)

    @JvmStatic fun sanitizeXml(raw: String): String {
        val clean = declarations.replace(raw.take(MAX_LENGTH).filter { it == '\n' || it == '\r' || it == '\t' || it >= ' ' && it != '\uFEFF' }, "").trimStart()
        return tags.replace(bareAmpersand.replace(clean, "&amp;")) { match ->
            if (match.groupValues[1] == "/") return@replace "</" + match.groupValues[2] + ">"
            val names = HashSet<String>()
            buildString {
                append('<').append(match.groupValues[2])
                attributes.findAll(match.groupValues[3]).forEach { attribute ->
                    val name = attribute.groupValues[1]
                    if (names.add(name)) {
                        val value = attribute.groups[2]?.value ?: attribute.groups[3]?.value ?: attribute.groupValues[4]
                        append(' ').append(name).append("=\"").append(value.replace("\"", "&quot;").replace("<", "&lt;")).append('"')
                    }
                }
                if (match.groupValues[2].substringAfter(':') == "tt") {
                    val namespaces = mapOf("xmlns" to "http://www.w3.org/ns/ttml", "xmlns:ttm" to "http://www.w3.org/ns/ttml#metadata", "xmlns:ttp" to "http://www.w3.org/ns/ttml#parameter", "xmlns:itunes" to "http://music.apple.com/lyric-ttml-internal")
                    namespaces.forEach { (name, uri) -> if (names.add(name)) append(' ').append(name).append("=\"").append(uri).append('"') }
                }
                append(match.groupValues[4]).append('>')
            }
        }
    }

    @JvmStatic @JvmOverloads
    fun normalizeChildTime(raw: String?, parentStartMs: Long = 0L, frameRate: Double = 30.0, tickRate: Double = 1.0, relative: Boolean = false): Long {
        if (raw.isNullOrBlank()) return parentStartMs
        val value = raw.trim()
        val rate = frameRate.takeIf { it.isFinite() && it > 0 } ?: 30.0
        val ticks = tickRate.takeIf { it.isFinite() && it > 0 } ?: 1.0
        val milliseconds = when {
            ':' in value -> {
                val parts = value.split(':')
                when (parts.size) {
                    2 -> (parts[0].toDoubleOrNull() ?: return parentStartMs) * 60_000 + (parts[1].toDoubleOrNull() ?: return parentStartMs) * 1000
                    3, 4 -> (parts[0].toDoubleOrNull() ?: return parentStartMs) * 3_600_000 + (parts[1].toDoubleOrNull() ?: return parentStartMs) * 60_000 + (parts[2].toDoubleOrNull() ?: return parentStartMs) * 1000 + if (parts.size == 4) (parts[3].toDoubleOrNull() ?: return parentStartMs) * 1000 / rate else 0.0
                    else -> return parentStartMs
                }
            }
            value.endsWith("ms") -> value.dropLast(2).toDoubleOrNull() ?: return parentStartMs
            else -> {
                val suffix = value.last()
                val amount = (if (suffix.isLetter()) value.dropLast(1) else value).toDoubleOrNull() ?: return parentStartMs
                amount * when (suffix) { 'h' -> 3_600_000.0; 'm' -> 60_000.0; 'f' -> 1000 / rate; 't' -> 1000 / ticks; else -> 1000.0 }
            }
        }
        if (!milliseconds.isFinite() || milliseconds < 0 || milliseconds >= Long.MAX_VALUE / 2.0) return parentStartMs
        val time = milliseconds.roundToLong()
        return if (relative && ':' !in value) (parentStartMs + time).coerceAtLeast(parentStartMs) else time
    }

    @JvmStatic fun parse(raw: String): List<LyricLine> = parse(raw) { Xml.newPullParser() }

    internal fun parse(raw: String, parserFactory: () -> XmlPullParser): List<LyricLine> {
        val sanitized = sanitizeXml(raw)
        return try {
            val parser = parserFactory()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(StringReader(sanitized))
            val collector = Collector()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val values = HashMap<String, String>()
                        for (index in 0 until parser.attributeCount) values[parser.getAttributeName(index).substringAfter(':')] = parser.getAttributeValue(index)
                        collector.start(parser.name.substringAfter(':'), values)
                    }
                    XmlPullParser.END_TAG -> collector.end(parser.name.substringAfter(':'))
                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> collector.text(parser.text)
                }
                event = parser.next()
            }
            collector.finish()
        } catch (_: Exception) { parseWithRegexFallback(sanitized) }
    }

    @JvmStatic fun parseWithRegexFallback(raw: String): List<LyricLine> {
        val source = sanitizeXml(raw)
        val collector = Collector()
        var offset = 0
        for (match in tags.findAll(source)) {
            if (match.range.first > offset) collector.text(source.substring(offset, match.range.first))
            val name = match.groupValues[2].substringAfter(':')
            if (match.groupValues[1] == "/") collector.end(name) else {
                val values = attributes.findAll(match.groupValues[3]).associate {
                    it.groupValues[1].substringAfter(':') to (it.groups[2]?.value ?: it.groups[3]?.value ?: it.groupValues[4])
                }
                collector.start(name, values)
                if (match.groupValues[4] == "/") collector.end(name)
            }
            offset = match.range.last + 1
        }
        if (offset < source.length) collector.text(source.substring(offset))
        return collector.finish()
    }

    internal fun stripMarkup(raw: String): String {
        val withoutTags = markup.replace(raw, "")
        return markup.replace(entities.replace(withoutTags) { match ->
            when (val entity = match.groupValues[1]) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
                else -> runCatching { String(Character.toChars(if (entity.startsWith("#x")) entity.drop(2).toInt(16) else entity.drop(1).toInt())) }.getOrDefault("")
            }
        }, "")
    }

    private class LineBuilder(val start: Long, var end: Long, val background: Boolean, val agent: String?) {
        val content = StringBuilder()
        val words = ArrayList<LyricWord>()
        val backing = ArrayList<LyricLine>()
        var relativeChildren: Boolean? = null
        fun build(): LyricLine {
            end = maxOf(end, words.maxOfOrNull { it.absoluteStartTimeMs + it.durationMs } ?: start)
            val original = content.toString()
            val leading = original.length - original.trimStart().length
            val text = original.trim()
            val timedWords = words.mapNotNull { word ->
                val first = (word.charRange.first - leading).coerceAtLeast(0)
                val last = (word.charRange.last - leading).coerceAtMost(text.lastIndex)
                if (first > last) null else word.copy(text = text.substring(first..last), charRange = first..last)
            }
            return LyricLine(start, text, isWordByWord = timedWords.isNotEmpty(), words = timedWords, endTimeMs = end, isBackground = background, agent = agent, backgroundVocals = backing)
        }
    }

    private data class Frame(val name: String, val start: Long, val end: Long, val timed: Boolean, val line: LineBuilder?, val offset: Int, val wordCount: Int, val ownsLine: Boolean)

    private class Collector {
        private val stack = ArrayDeque<Frame>()
        private val lines = ArrayList<LyricLine>()
        private var frameRate = 30.0
        private var tickRate = 1.0
        fun start(name: String, attrs: Map<String, String>) {
            if (stack.size >= 128) return
            // Head metadata can contain copies of the body paragraphs.
            if (name == "head" || name == "metadata" || stack.any { it.name == "head" || it.name == "metadata" }) {
                stack.addLast(Frame(name, 0L, 0L, false, null, 0, 0, false))
                return
            }
            if (name == "tt") {
                frameRate = attrs["frameRate"]?.toDoubleOrNull() ?: 30.0
                val multiplier = attrs["frameRateMultiplier"]?.split(' ')
                if (multiplier?.size == 2) frameRate *= (multiplier[0].toDoubleOrNull() ?: 1.0) / (multiplier[1].toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0)
                tickRate = attrs["tickRate"]?.toDoubleOrNull() ?: 1.0
            }
            if (name == "p" && stack.any { it.name == "p" }) end("p")
            val parent = stack.peekLast()
            val owner = parent?.line
            val rawStart = attrs["begin"]
            val rawTime = normalizeChildTime(rawStart, 0, frameRate, tickRate)
            if (name == "span" && owner != null && rawStart != null && owner.relativeChildren == null) owner.relativeChildren = ':' !in rawStart && rawTime < owner.start
            val relative = name == "span" && owner?.relativeChildren == true
            val relativeOffset = relative || name in listOf("p", "div", "body") && rawStart != null && ':' !in rawStart
            val start = normalizeChildTime(rawStart, parent?.start ?: 0L, frameRate, tickRate, relativeOffset)
            val end = attrs["end"]?.let { normalizeChildTime(it, if (relativeOffset) parent?.start ?: 0L else 0L, frameRate, tickRate, relativeOffset) }
                ?: attrs["dur"]?.let { start + normalizeChildTime(it, 0, frameRate, tickRate) }
                ?: parent?.end ?: 0L
            val background = attrs["role"] == "x-bg" || owner?.background == true
            val ownsLine = name == "p" || name == "span" && attrs["role"] == "x-bg" && owner?.background != true
            val line = if (ownsLine) LineBuilder(start, end, background, attrs["agent"] ?: owner?.agent) else owner
            stack.addLast(Frame(name, start, end, rawStart != null, line, line?.content?.length ?: 0, line?.words?.size ?: 0, ownsLine))
            if (name == "br") text(" ")
        }
        fun text(raw: String) {
            val frame = stack.peekLast() ?: return
            val line = frame.line ?: return
            val text = whitespace.replace(stripMarkup(raw), " ")
            if (text.isEmpty()) return
            line.content.append(if (line.content.endsWith(" ")) text.trimStart() else text)
        }
        fun end(name: String) {
            if (stack.none { it.name == name }) return
            while (stack.isNotEmpty()) {
                val frame = stack.removeLast()
                val line = frame.line
                if (line != null && frame.name == "span" && frame.timed && line.words.size == frame.wordCount) {
                    val segment = line.content.substring(frame.offset)
                    val first = frame.offset + segment.length - segment.trimStart().length
                    val last = line.content.length - (segment.length - segment.trimEnd().length) - 1
                    if (first <= last) line.words.add(LyricWord(line.content.substring(first..last), frame.start, (frame.end - frame.start).coerceAtLeast(0), first..last))
                }
                if (frame.ownsLine && line != null) {
                    val built = line.build()
                    val parentLine = stack.peekLast()?.line
                    if (built.content.isNotBlank() || built.backgroundVocals.isNotEmpty()) {
                        if (built.isBackground && parentLine != null) parentLine.backing.add(built) else lines.add(built)
                    }
                }
                if (frame.name == name) break
            }
        }
        fun finish(): List<LyricLine> {
            while (stack.isNotEmpty()) end(requireNotNull(stack.peekLast()).name)
            return lines.sortedBy { it.startTimeMs }
        }
    }
}
