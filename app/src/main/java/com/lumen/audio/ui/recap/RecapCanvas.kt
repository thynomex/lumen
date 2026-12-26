package com.lumen.audio.ui.recap

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.cos
import kotlin.math.sin

/** Deterministic 9:16 recap stage with scene-specific motion and artwork composition. */
internal class RecapCanvas(
    val stats: RecapAggregates,
    val period: String,
    val covers: Map<String, Bitmap>,
    val accent: Int
) {
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bold = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val medium = Typeface.create("sans-serif", Typeface.BOLD)
    private val songs = stats.topTracks
    private val artists = stats.topArtists
    private val minutes = stats.totals.durationMs / 60000
    private val yellow = Color.rgb(250, 255, 73)
    private val green = Color.rgb(137, 255, 154)
    private val pink = Color.rgb(244, 73, 116)
    private val ink = Color.rgb(18, 18, 18)

    private fun clamp(v: Float) = v.coerceIn(0f, 1f)
    private fun smooth(v: Float): Float { val t = clamp(v); return t * t * (3f - 2f * t) }
    private fun progress(ms: Long, scene: RecapScene) = clamp((ms - scene.startMs).toFloat() / scene.lengthMs.toFloat())

    private fun setText(size: Float, color: Int, face: Typeface = medium, align: Paint.Align = Paint.Align.CENTER) {
        text.textSize = size; text.color = color; text.typeface = face; text.textAlign = align
        text.style = Paint.Style.FILL; text.shader = null; text.alpha = 255
    }

    private fun label(c: Canvas, value: String, x: Float, y: Float, size: Float, color: Int = Color.WHITE,
                      face: Typeface = medium, maxWidth: Float = 950f) {
        setText(size, color, face)
        c.drawText(TextUtils.ellipsize(value.ifBlank { "Unknown" }, text, maxWidth, TextUtils.TruncateAt.END).toString(), x, y, text)
    }

    private fun left(c: Canvas, value: String, x: Float, y: Float, size: Float, color: Int = Color.WHITE,
                     face: Typeface = medium, maxWidth: Float = 900f) {
        setText(size, color, face, Paint.Align.LEFT)
        c.drawText(TextUtils.ellipsize(value.ifBlank { "Unknown" }, text, maxWidth, TextUtils.TruncateAt.END).toString(), x, y, text)
    }

    private fun background(c: Canvas, top: Int, middle: Int, bottom: Int) {
        text.shader = LinearGradient(0f, 0f, 0f, 1920f, intArrayOf(top, middle, bottom), floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 1080f, 1920f, text); text.shader = null
    }

    private fun art(id: String?): Bitmap? = id?.let(covers::get)
    private fun songArt(index: Int) = songs.getOrNull(index)?.let { art(it.thumbnailUrl) }
    private fun artistArt(index: Int) = artists.getOrNull(index)?.let { art(it.thumbnailUrl) }

    private fun roundedArt(c: Canvas, bitmap: Bitmap?, rect: RectF, radius: Float, rotation: Float = 0f, alpha: Int = 255) {
        if (bitmap == null) {
            text.color = Color.WHITE; text.alpha = (alpha * .14f).toInt(); c.drawRoundRect(rect, radius, radius, text); text.alpha = 255; return
        }
        val side = minOf(bitmap.width, bitmap.height)
        val src = Rect((bitmap.width - side) / 2, (bitmap.height - side) / 2, (bitmap.width + side) / 2, (bitmap.height + side) / 2)
        c.save(); c.rotate(rotation, rect.centerX(), rect.centerY())
        c.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
        artPaint.alpha = alpha; c.drawBitmap(bitmap, src, rect, artPaint); artPaint.alpha = 255; c.restore()
    }

    private fun stadium(c: Canvas, cx: Float, cy: Float, width: Float, height: Float, color: Int, rotation: Float, alpha: Int = 255) {
        text.style = Paint.Style.STROKE; text.strokeWidth = 18f; text.color = color; text.alpha = alpha
        c.save(); c.rotate(rotation, cx, cy); c.drawRoundRect(RectF(cx - width / 2, cy - height / 2, cx + width / 2, cy + height / 2), height / 2, height / 2, text); c.restore()
        text.style = Paint.Style.FILL; text.alpha = 255
    }

    private fun rings(c: Canvas, color: Int, p: Float, dark: Boolean = false) {
        for (i in 0..8) {
            val width = 440f + i * 82f + sin(p * 6.28f + i) * 18f
            val height = 260f + i * 66f
            stadium(c, 540f, 840f, width, height, color, p * 360f + i * 7f, if (dark) 28 else 48)
        }
    }

    private fun footer(c: Canvas, color: Int = Color.WHITE) = label(c, "LUMEN  /  LISTENING RECAP", 540f, 1810f, 30f, color, medium)

    private fun opening(c: Canvas, p: Float) {
        background(c, Color.rgb(244, 249, 250), Color.rgb(248, 250, 150), yellow)
        val enter = smooth(p * 1.25f)
        songs.take(5).forEachIndexed { index, row ->
            val x = 110f + index * 215f; val y = 470f + sin(p * 5f + index) * 24f + (1f - enter) * 180f
            roundedArt(c, art(row.thumbnailUrl), RectF(x, y, x + 184f, y + 184f), 34f, (index - 2) * 7f + p * 20f, (enter * 235).toInt())
        }
        label(c, "YOUR", 540f, 1030f - (1f - enter) * 90f, 72f, ink, bold)
        label(c, period.uppercase(), 540f, 1155f - (1f - enter) * 90f, 144f, ink, bold, 1000f)
        label(c, "a year in music", 540f, 1280f, 42f, ink, medium); footer(c, ink)
    }

    private fun montage(c: Canvas, p: Float) {
        background(c, Color.rgb(245, 246, 248), Color.rgb(248, 250, 150), yellow)
        songs.take(8).forEachIndexed { index, row ->
            val enter = smooth(p); val angle = (index - 3.5f) * 9f * (1f - enter); val spread = (1f - enter) * (index - 3.5f) * 190f
            val size = 250f + enter * 450f; val rect = RectF(540f - size / 2 + spread, 830f - size / 2 + spread * .18f, 540f + size / 2 + spread, 830f + size / 2 + spread * .18f)
            roundedArt(c, art(row.thumbnailUrl), rect, 48f, angle, 205)
        }
        stadium(c, 540f, 830f, 730f, 730f, ink, p * 22f, 130)
        label(c, "MOMENTS", 540f, 1485f, 50f, ink, bold); label(c, "stitched together", 540f, 1555f, 38f, ink); footer(c, ink)
    }

    private fun titleRing(c: Canvas, p: Float) {
        background(c, Color.rgb(255, 250, 180), yellow, Color.rgb(246, 242, 61)); rings(c, ink, p)
        stadium(c, 540f, 815f, 770f, 430f, ink, p * 12f)
        roundedArt(c, songArt(0), RectF(270f, 570f, 810f, 1060f), 34f, 0f, 245)
        text.color = Color.argb(130, 255, 255, 255); c.drawRect(270f, 570f, 810f, 1060f, text)
        label(c, period, 540f, 170f, 42f, ink, bold); label(c, "RECAP", 540f, 1380f, 82f, ink, bold); label(c, "your soundtrack, in motion", 540f, 1460f, 36f, ink); footer(c, ink)
    }

    private fun albumWall(c: Canvas, p: Float) {
        background(c, Color.rgb(15, 15, 16), Color.rgb(39, 39, 45), Color.BLACK)
        val pool = (songs.mapNotNull { it.thumbnailUrl } + stats.topAlbums.mapNotNull { it.thumbnailUrl }).distinct().take(12)
        pool.forEachIndexed { index, id ->
            val col = index % 3; val row = index / 3; val size = 260f + smooth(p) * 95f
            val x = 100f + col * 300f - (size - 260f) / 2; val y = 250f + row * 310f - (size - 260f) / 2
            roundedArt(c, art(id), RectF(x, y, x + size, y + size), 22f, sin(p * 4f + index) * 2f, (220 - row * 12).coerceAtLeast(110))
        }
        text.color = Color.argb((150 * smooth(p)).toInt(), 0, 0, 0); c.drawRect(0f, 0f, 1080f, 1920f, text)
        label(c, "YOUR MUSIC", 540f, 1370f, 46f, Color.WHITE, bold); label(c, minutes.toString() + " MINUTES", 540f, 1505f, 112f, Color.WHITE, bold, 1000f)
        label(c, "across " + stats.distinctTrackCount + " different songs", 540f, 1580f, 34f, Color.WHITE); footer(c)
    }

    private fun statement(c: Canvas, p: Float) {
        background(c, Color.rgb(219, 255, 224), green, Color.rgb(93, 237, 127)); val pulse = 1f + sin(p * 12.56f) * .05f
        for (i in 0..5) { text.style = Paint.Style.STROKE; text.strokeWidth = 12f - i; text.color = Color.argb(55 - i * 7, 255, 255, 255); c.drawCircle(540f, 840f, (170f + i * 95f) * pulse, text) }
        text.style = Paint.Style.FILL; label(c, "YOU LISTENED", 540f, 350f, 44f, ink, bold); label(c, "FOR", 540f, 445f, 44f, ink, bold)
        label(c, minutes.toString() + " MINUTES", 540f, 625f, 112f, ink, bold, 1000f); label(c, "of your own soundtrack", 540f, 720f, 38f, ink)
        roundedArt(c, songArt(0), RectF(360f, 980f, 720f, 1340f), 42f, sin(p * 4f) * 3f, 235); footer(c, ink)
    }

    private fun supporting(c: Canvas, p: Float) {
        background(c, Color.rgb(255, 247, 255), Color.rgb(255, 188, 222), pink); label(c, "AND YOU FOUND", 540f, 390f - (1f - smooth(p)) * 80f, 44f, ink, bold)
        label(c, stats.firstPlays.toString(), 540f, 860f, 260f, ink, bold); label(c, "new songs", 540f, 1010f, 64f, ink, bold); label(c, "worth keeping", 540f, 1090f, 38f, ink)
        roundedArt(c, songArt(1), RectF(390f, 1230f, 690f, 1530f), 34f, p * -6f, 230); footer(c, ink)
    }

    private fun topTracks(c: Canvas, p: Float) {
        background(c, Color.rgb(249, 250, 252), Color.rgb(246, 251, 137), yellow); label(c, "YOUR HEAVY ROTATION", 540f, 300f, 50f, ink, bold)
        songs.take(3).forEachIndexed { index, row ->
            val enter = smooth((p * 1.35f - index * .22f).coerceIn(0f, 1f)); val y = 520f + index * 345f + (1f - enter) * 250f
            text.color = Color.argb(90, 0, 0, 0); c.drawRoundRect(RectF(48f, y - 110f, 1032f, y + 145f), 42f, 42f, text)
            label(c, "0" + (index + 1), 138f, y + 25f, 76f, ink, bold); roundedArt(c, art(row.thumbnailUrl), RectF(220f, y - 75f, 370f, y + 75f), 24f, (index - 1) * 4f, (210 * enter).toInt())
            left(c, row.title, 410f, y - 5f, 42f, ink, bold, 550f); left(c, row.artist, 410f, y + 48f, 28f, ink, medium, 550f); left(c, row.count.toString() + " plays", 850f, y + 48f, 25f, ink, medium, 180f)
        }
        footer(c, ink)
    }

    private fun featureTrack(c: Canvas, p: Float) {
        background(c, Color.rgb(20, 20, 21), Color.rgb(75, 47, 79), Color.BLACK); rings(c, pink, p, true)
        roundedArt(c, songArt(0), RectF(170f, 380f, 910f, 1120f), 44f, sin(p * 3f) * 2f, 240); text.color = Color.argb(145, 0, 0, 0); c.drawRect(170f, 890f, 910f, 1120f, text)
        label(c, "YOUR TOP SONG", 540f, 270f, 44f, Color.WHITE, bold); label(c, songs.firstOrNull()?.title.orEmpty(), 540f, 1010f, 50f, Color.WHITE, bold, 680f); label(c, songs.firstOrNull()?.artist.orEmpty(), 540f, 1070f, 30f, Color.WHITE, medium, 680f)
        label(c, (songs.firstOrNull()?.count ?: 0).toString() + " PLAYS", 540f, 1330f, 44f, Color.WHITE, bold); footer(c)
    }

    private fun topArtistFrame(c: Canvas, p: Float) {
        background(c, Color.rgb(239, 255, 244), green, Color.rgb(76, 225, 126)); stadium(c, 540f, 840f, 780f, 1020f, Color.WHITE, sin(p * 3f) * 2f, 190)
        roundedArt(c, artistArt(0), RectF(230f, 390f, 850f, 1010f), 36f); label(c, "YOUR TOP ARTIST", 540f, 260f, 46f, ink, bold)
        label(c, artists.firstOrNull()?.artist ?: "No artist credit", 540f, 1210f, 68f, ink, bold, 920f); label(c, (artists.firstOrNull()?.durationMs?.div(60000) ?: 0).toString() + " MINUTES TOGETHER", 540f, 1290f, 32f, ink); footer(c, ink)
    }

    private fun artistCrew(c: Canvas, p: Float) {
        background(c, Color.rgb(245, 255, 247), green, Color.rgb(108, 245, 139)); label(c, "THE VOICES THAT STAYED", 540f, 320f, 46f, ink, bold)
        artists.take(5).forEachIndexed { index, row ->
            val y = 600f + index * 178f + sin(p * 4f + index) * 12f; roundedArt(c, art(row.thumbnailUrl), RectF(72f, y - 54f, 180f, y + 54f), 54f)
            left(c, row.artist, 220f, y + 12f, 46f, ink, bold, 700f); left(c, row.count.toString() + " plays", 820f, y + 10f, 27f, ink, medium, 180f)
        }
        footer(c, ink)
    }

    private fun artistMarquee(c: Canvas, p: Float) {
        background(c, Color.rgb(255, 243, 249), pink, Color.rgb(242, 74, 125)); val name = (artists.getOrNull(1)?.artist ?: artists.firstOrNull()?.artist ?: "YOUR ARTISTS").uppercase(); val offset = (p * 460f) % 460f
        for (i in -1..3) { label(c, name, 540f + offset + i * 460f, 760f, 98f, Color.WHITE, bold, 440f); label(c, name, 540f - offset + i * 460f, 910f, 98f, Color.WHITE, bold, 440f) }
        roundedArt(c, artistArt(1), RectF(315f, 1060f, 765f, 1510f), 42f, sin(p * 4f) * 3f, 235); label(c, (artists.getOrNull(1)?.count ?: 0).toString() + " PLAYS", 540f, 1630f, 38f, Color.WHITE, bold); footer(c)
    }

    private fun artistLegend(c: Canvas, p: Float) {
        background(c, Color.rgb(10, 10, 11), Color.rgb(40, 17, 27), Color.BLACK); val artist = artists.firstOrNull()
        roundedArt(c, artistArt(0), RectF(180f, 250f, 900f, 970f), 52f, sin(p * 2f) * 2f, 248); text.color = Color.argb(155, 0, 0, 0); c.drawRect(180f, 700f, 900f, 970f, text)
        label(c, "THE ONE YOU PLAYED MOST", 540f, 210f, 40f, Color.WHITE, bold); label(c, artist?.artist ?: "No artist credit", 540f, 900f, 70f, Color.WHITE, bold, 920f)
        label(c, (artist?.count ?: 0).toString() + " plays  ·  " + (artist?.durationMs?.div(60000) ?: 0) + " minutes", 540f, 1030f, 34f, Color.WHITE); label(c, "YOUR MUSIC HAS A CENTER OF GRAVITY", 540f, 1370f, 42f, Color.WHITE, bold, 900f); footer(c)
    }

    private fun cluster(c: Canvas, p: Float) {
        background(c, Color.rgb(255, 230, 239), pink, Color.rgb(226, 46, 103)); val pool = (songs.mapNotNull { it.thumbnailUrl } + stats.topAlbums.mapNotNull { it.thumbnailUrl }).distinct().take(10)
        pool.forEachIndexed { index, id ->
            val angle = index * 36f + p * 25f; val radius = 190f + (index % 3) * 110f; val cx = 540f + cos(Math.toRadians(angle.toDouble())).toFloat() * radius; val cy = 820f + sin(Math.toRadians(angle.toDouble())).toFloat() * radius; val size = 170f + (index % 2) * 50f
            roundedArt(c, art(id), RectF(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2), 36f, angle / 5f, (220 * (1f - p * .35f)).toInt())
        }
        label(c, "YOUR", 540f, 1450f, 48f, Color.WHITE, bold); label(c, period, 540f, 1570f, 118f, Color.WHITE, bold); footer(c)
    }

    private fun summary(c: Canvas, p: Float) {
        background(c, Color.rgb(255, 214, 227), pink, Color.rgb(229, 48, 106)); rings(c, Color.WHITE, p, true); val card = RectF(255f, 500f, 825f, 1070f)
        roundedArt(c, songArt(0), card, 42f); text.color = Color.argb(150, 0, 0, 0); c.drawRect(card.left, 820f, card.right, card.bottom, text)
        label(c, "THIS WAS YOUR", 540f, 260f, 42f, Color.WHITE, bold); label(c, "SOUNDTRACK", 540f, 345f, 82f, Color.WHITE, bold)
        label(c, minutes.toString() + " min  ·  " + stats.totals.playCount + " plays  ·  " + stats.distinctTrackCount + " songs", 540f, 1300f, 34f, Color.WHITE, medium, 940f)
        label(c, songs.firstOrNull()?.title.orEmpty(), 540f, 1430f, 48f, Color.WHITE, bold, 850f); label(c, songs.firstOrNull()?.artist.orEmpty(), 540f, 1500f, 30f, Color.WHITE, medium, 850f); footer(c)
    }

    fun draw(c: Canvas, ms: Long) {
        c.save(); c.clipRect(0f, 0f, 1080f, 1920f)
        when (val scene = RecapMotion.at(ms)) {
            RecapScene.Opening -> opening(c, progress(ms, scene))
            RecapScene.Time -> montage(c, progress(ms, scene))
            RecapScene.Plays -> titleRing(c, progress(ms, scene))
            RecapScene.Tracks -> albumWall(c, progress(ms, scene))
            RecapScene.Discovery -> statement(c, progress(ms, scene))
            RecapScene.TopSong -> supporting(c, progress(ms, scene))
            RecapScene.Countdown -> topTracks(c, progress(ms, scene))
            RecapScene.TopArtist -> featureTrack(c, progress(ms, scene))
            RecapScene.Artists -> topArtistFrame(c, progress(ms, scene))
            RecapScene.Albums -> artistCrew(c, progress(ms, scene))
            RecapScene.Peak -> artistMarquee(c, progress(ms, scene))
            RecapScene.Streak -> artistLegend(c, progress(ms, scene))
            RecapScene.Summary -> cluster(c, progress(ms, scene))
        }
        c.restore()
    }
}
