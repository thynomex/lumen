package com.lumen.audio.ui.recap

import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.sin

/** The preview and both exporters use the same 1080 by 1920 drawing coordinates. */
internal class RecapCanvas(
    val stats: RecapAggregates, val period: String, val covers: Map<String, Bitmap>, val accent: Int
) {
    private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private val plain = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val dark = androidx.core.graphics.ColorUtils.blendARGB(accent, Color.BLACK, 0.77f)
    private val light = androidx.core.graphics.ColorUtils.blendARGB(accent, Color.WHITE, 0.66f)
    private val gradient = LinearGradient(0f, 0f, 640f, 1920f, dark, Color.rgb(12,12,16), Shader.TileMode.CLAMP)
    private val rings = SweepGradient(540f, 817f, intArrayOf(light, accent, dark, light), null)
    private val songs = stats.topTracks
    private val artists = stats.topArtists
    private val minutes = stats.totals.durationMs / 60000
    private fun lines(scene: RecapScene): List<String> = when (scene) {
        RecapScene.Countdown -> songs.take(5).mapIndexed { i, row -> "#" + (i+1) + "   " + row.title + "   ·   " + row.count + " plays" }
        RecapScene.Artists -> artists.mapIndexed { i, row -> "#" + (i+1) + "   " + row.artist + "   ·   " + row.durationMs/60000 + " min   ·   " + row.count + " plays" }
        RecapScene.Albums -> stats.topAlbums.mapIndexed { i, row -> "#" + (i+1) + "   " + row.albumName + "   ·   " + row.count + " plays" }
        else -> emptyList()
    }
    private val lists = RecapScene.entries.associateWith(::lines)
    private val titles = listOf("Your music", "Time listening", "Plays", "Different songs", "First listens", "Your top song", "On repeat", "Your top artist", "Top artists", "Top albums", "Your peak hour", "Longest streak", "Your recap")
    private val headlines = listOf(period, "$minutes min", stats.totals.playCount.toString(), stats.distinctTrackCount.toString(),
        stats.firstPlays.toString(), songs.firstOrNull()?.title.orEmpty(), "", artists.firstOrNull()?.artist ?: "No artist credit", "", "",
        stats.peakHour?.let { it.toString().padStart(2, '0') + ":00" } ?: "Unavailable", stats.listeningStreakDays.toString() + " days", "$minutes min")
    private val captions = listOf("Your listening history", "With your favorite tracks", "Each play lasted at least 30 seconds", "Across your listening history", "Songs you heard for the first time",
        songs.firstOrNull()?.let { it.artist + "   ·   " + it.count + " plays" }.orEmpty(), "",
        artists.firstOrNull()?.let { (it.durationMs/60000).toString() + " min   ·   " + it.count + " plays" }.orEmpty(), "", "", "Local time when you listened", "Consecutive days listening",
        stats.distinctTrackCount.toString() + " songs   ·   " + stats.totals.playCount + " plays")
    private fun label(c: Canvas, value: String, y: Float, size: Float, big: Boolean = false, tint: Int = Color.WHITE) {
        ink.typeface = if (big) bold else plain
        ink.textAlign = Paint.Align.CENTER
        ink.textSize = size
        ink.color = tint
        val width = ink.measureText(value)
        if (width > 936f) ink.textSize = (size * 936f / width).coerceAtLeast(38f)
        c.drawText(TextUtils.ellipsize(value, ink, 936f, TextUtils.TruncateAt.END).toString(), 540f, y, ink)
    }
    fun draw(c: Canvas, ms: Long) {
        val scene = RecapMotion.at(ms)
        val t = ((ms - scene.startMs).toFloat() / scene.lengthMs).coerceIn(0f, 1f)
        c.save()
        c.clipRect(0f, 0f, 1080f, 1920f)
        ink.shader = gradient
        c.drawRect(0f, 0f, 1080f, 1920f, ink)
        c.save()
        c.rotate(ms * 0.006f, 540f, 817f)
        ink.shader = rings
        ink.style = Paint.Style.STROKE
        for (n in 0..17) {
            val r = 328f + n * 42f + 21f * sin(ms * 0.0018f + n * 0.4f)
            ink.strokeWidth = 15f - n * .6f
            ink.alpha = if (lists.getValue(scene).isEmpty()) 135 - 7*n else 46 - 2*n
            c.drawRoundRect(540f-r,817f-r,540f+r,817f+r,r*.67f,r*.67f,ink)
        }
        c.restore()
        ink.style = Paint.Style.FILL
        ink.shader = null
        ink.alpha = 255
        label(c,"L U M E N     /     " + period,208f,37f,true,light)
        c.translate(0f, 48f * (1f-t*6).coerceAtLeast(0f))
        label(c,titles[scene.ordinal],365f,86f,true)
        val rows = lists.getValue(scene)
        if (rows.isNotEmpty()) {
            rows.forEachIndexed { i, title ->
                val y = 615f + 196f*i
                ink.color = 0x65000000
                c.drawRoundRect(44f,y-96f,1036f,y+54f,42f,42f,ink)
                label(c,title,y,52f,true)
            }
        } else if (scene == RecapScene.Albums || scene == RecapScene.Artists) {
            label(c,"No matching credits yet",925f,60f,true)
        } else {
            val art = (if (scene == RecapScene.TopArtist) artists.firstOrNull()?.thumbnailUrl else null)
                ?.let(covers::get) ?: songs.firstOrNull()?.thumbnailUrl?.let(covers::get)
            if (art != null) {
                val r = 287f + 15f*t
                val dest = RectF(540f-r,817f-r,540f+r,817f+r)
                val side = minOf(art.width, art.height)
                val x = (art.width-side)/2
                val y = (art.height-side)/2
                c.save()
                c.clipPath(Path().apply { addRoundRect(dest,86f,86f,Path.Direction.CW) })
                c.drawBitmap(art,Rect(x,y,x+side,y+side),dest,ink)
                c.restore()
            } else label(c,"♫",916f,260f,true,light)
            label(c,headlines[scene.ordinal],1375f,155f,true)
            label(c,captions[scene.ordinal],1490f,51f,false,light)
            if (scene == RecapScene.Summary) label(c,songs.firstOrNull()?.title.orEmpty(),1625f,55f,true)
        }
        label(c,"Lumen  /  Listening Recap",1750f,36f,false,light)
        c.restore()
    }
}
