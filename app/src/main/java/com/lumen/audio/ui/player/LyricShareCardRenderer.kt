package com.lumen.audio.ui.player

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.lumen.audio.BuildConfig
import com.lumen.audio.model.ArtistCredit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

object LyricShareCardRenderer {
    enum class Format(val label: String, val height: Int) { PORTRAIT("4:5", 1350), STORY("Story 9:16", 1920), SQUARE("Square", 1080) }
    enum class Alignment(val label: String) { LEFT("Left"), CENTER("Center"), RIGHT("Right") }
    const val MAX_LINES = 12
    const val MAX_CHARACTERS = 450
    private val lineBreaks = Regex("[\\r\\n]+")
    private fun clean(line: String) = line.trim().replace(lineBreaks, " ")

    fun canSelect(lines: List<String>, indices: Set<Int>): Boolean =
        indices.size in 1..MAX_LINES && indices.all { it in lines.indices && lines[it].isNotBlank() } &&
            indices.sumOf { clean(lines[it]).length } <= MAX_CHARACTERS

    /** Keep source order, including intentional repeated lyrics at distinct indices. */
    fun selectedLines(lines: List<String>, indices: Set<Int>): List<String> {
        require(canSelect(lines, indices)) { "Select up to $MAX_LINES nonblank lines and $MAX_CHARACTERS characters" }
        return indices.sorted().map { clean(lines[it]) }
    }

    suspend fun render(
        title: String, artist: String, lines: List<String>, accentColor: Int, artwork: Bitmap? = null,
        format: Format = Format.PORTRAIT, alignment: Alignment = Alignment.LEFT
    ): ByteArray = withContext(Dispatchers.Default) {
        val quote = selectedLines(lines, lines.indices.toSet()).joinToString("\n")
        val height = format.height
        val bitmap = Bitmap.createBitmap(1080, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            fun blend(factor: Float) = Color.rgb((Color.red(accentColor) * factor).toInt(), (Color.green(accentColor) * factor).toInt(), (Color.blue(accentColor) * factor).toInt())
            val light = androidx.core.graphics.ColorUtils.calculateContrast(Color.WHITE, accentColor or Color.BLACK) < 4.5
            val top = if (light) androidx.core.graphics.ColorUtils.blendARGB(accentColor, Color.WHITE, 0.38f) else blend(0.75f)
            val bottom = if (light) androidx.core.graphics.ColorUtils.blendARGB(accentColor, Color.WHITE, 0.78f) else blend(0.2f)
            val ink = if (light) Color.BLACK else Color.WHITE
            paint.shader = LinearGradient(0f, 0f, 1080f, height.toFloat(), top, bottom, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 1080f, height.toFloat(), paint)
            paint.shader = null
            val cover = RectF(88f, 88f, 304f, 304f)
            if (artwork != null) {
                val save = canvas.save()
                canvas.clipPath(Path().apply { addRoundRect(cover, 30f, 30f, Path.Direction.CW) })
                val side = minOf(artwork.width, artwork.height)
                val source = Rect((artwork.width - side) / 2, (artwork.height - side) / 2, (artwork.width + side) / 2, (artwork.height + side) / 2)
                canvas.drawBitmap(artwork, source, cover, paint)
                canvas.restoreToCount(save)
            } else {
                paint.color = accentColor; canvas.drawRoundRect(cover, 30f, 30f, paint)
            }
            fun text(value: String, x: Float, y: Float, width: Int, size: Float, maxLines: Int, bold: Boolean = false): Int {
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = ink; textSize = size
                    typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
                }
                val layout = StaticLayout.Builder.obtain(value, 0, value.length, tp, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).setMaxLines(maxLines)
                    .setEllipsize(android.text.TextUtils.TruncateAt.END).setLineSpacing(8f, 1f).build()
                val save = canvas.save(); canvas.translate(x, y); layout.draw(canvas); canvas.restoreToCount(save)
                return layout.height
            }
            text(title, 344f, 120f, 648, 44f, 2, true)
            ArtistCredit.known(artist)?.let { text(it, 344f, 236f, 648, 30f, 1) }
            val align = when (alignment) {
                Alignment.LEFT -> Layout.Alignment.ALIGN_NORMAL
                Alignment.CENTER -> Layout.Alignment.ALIGN_CENTER
                Alignment.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            }
            fun quoteLayout(font: Float) = StaticLayout.Builder.obtain(quote, 0, quote.length,
                TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = font; typeface = Typeface.create("sans-serif", Typeface.BOLD) }, 904)
                .setAlignment(align).setIncludePad(false).setLineSpacing(font * 0.12f, 1f).build()
            val textHeight = height - 560
            var low = 8
            var high = 64
            while (low < high) {
                val mid = (low + high + 1) / 2
                if (quoteLayout(mid.toFloat()).height <= textHeight) low = mid else high = mid - 1
            }
            val save = canvas.save()
            canvas.translate(88f, 390f)
            quoteLayout(low.toFloat()).draw(canvas)
            canvas.restoreToCount(save)
            paint.color = if (light) 0x18000000 else 0x22FFFFFF
            canvas.drawRoundRect(RectF(88f, height - 140f, 342f, height - 72f), 34f, 34f, paint)
            text("Lumen", 116f, height - 123f, 210, 29f, 1, true)
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    suspend fun share(context: Context, png: ByteArray, instagramStory: Boolean = false) {
        val uri = withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "lumen_lyric_card.png")
            file.writeBytes(png)
            FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".fileprovider", file)
        }
        withContext(Dispatchers.Main) {
            if (instagramStory) {
                val story = Intent("com.instagram.share.ADD_TO_STORY").apply {
                    setPackage("com.instagram.android")
                    setDataAndType(uri, "image/png")
                    clipData = ClipData.newRawUri("Lyric story", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(story)
                    return@withContext
                } catch (_: android.content.ActivityNotFoundException) {
                    // A device without Instagram can still share the 9:16 image.
                } catch (_: SecurityException) {
                    // A restricted profile may have disabled direct story sharing.
                }
            }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("Lyric quote", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Share lyric card").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
