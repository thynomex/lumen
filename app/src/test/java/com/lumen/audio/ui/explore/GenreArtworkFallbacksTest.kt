package com.lumen.audio.ui.explore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenreArtworkFallbacksTest {
    @Test fun cardSizeKeepsCropAndSignedVideoParameters() {
        assertEquals(
            "https://yt3.googleusercontent.com/cover=w480-h480-l90-rj",
            "//yt3.googleusercontent.com/cover=w120-h120-l90-rj".genreCoverUrl()
        )
        assertEquals("https://lh3.googleusercontent.com/cover=s480", "https://lh3.googleusercontent.com/cover=s1200".genreCoverUrl())
        val video = "https://i.ytimg.com/vi/video/hqdefault.jpg?sqp=s100&rs=token"
        assertEquals(video, video.genreCoverUrl())
    }

    @Test fun releaseCategoriesHaveDistinctArtwork() {
        val titles = listOf(
            "Chill", "Commute", "Energize", "Feel Good", "Focus", "Gaming", "Party", "Romance",
            "Sad", "Sleep", "Workout", "African", "Arabic", "Bengali", "Bhojpuri", "Carnatic",
            "Gujarati", "Haryanvi", "Hindi", "Hindustani", "Kannada", "Malayalam", "Marathi",
            "Punjabi", "Tamil", "Telugu", "Desi Hip-Hop", "Devotional", "Family", "Ghazal",
            "Indian Indie", "Indian Pop", "Monsoon", "Classical", "Country", "Dance", "Decades",
            "Folk", "Hip-Hop", "Indie", "J-Pop", "Jazz", "K-Pop", "Latin", "Metal", "Pop",
            "R&B", "Reggae", "Rock"
        )
        val urls = titles.map { title ->
            fallbackGenreArtwork(title).also { assertTrue(title, it?.startsWith("https://") == true) }
        }
        assertEquals(titles.size, urls.distinct().size)
    }

    @Test fun aliasesAndOverlappingLabelsKeepReleasePrecedence() {
        assertEquals(
            "https://yt3.googleusercontent.com/5Wbm5UXl8JWjFxHXdnhhbFPT86rn-7KP0QEprpDUR2orURbk0VXsXWnEJ8drqQKzSdUd-LIJgScxHxF7uw=w120-h120-l90-rj",
            fallbackGenreArtwork("CHILL & Relax")
        )
        assertEquals(fallbackGenreArtwork("Workout"), fallbackGenreArtwork("Gym rock"))
        assertEquals(fallbackGenreArtwork("Desi Hip-Hop"), fallbackGenreArtwork("Desi Hip Hop"))
        assertEquals(fallbackGenreArtwork("Hindustani"), fallbackGenreArtwork("Hindi & Hindustani"))
        assertEquals(fallbackGenreArtwork("K-Pop"), fallbackGenreArtwork("KPOP hits"))
        assertEquals(fallbackGenreArtwork("R&B"), fallbackGenreArtwork("Soul"))
    }

    @Test fun unmappedLabelsHaveNoFallback() {
        assertNull(fallbackGenreArtwork(""))
        assertNull(fallbackGenreArtwork("Unlisted genre"))
    }
}
