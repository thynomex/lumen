package com.lumen.audio.ui.recap

import com.lumen.audio.data.db.HistoryArtistCount
import com.lumen.audio.data.db.HistorySongCount
import com.lumen.audio.data.db.HistoryTotals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RecapStoryModelTest {
    @Test fun emptySqlAggregatesStillBuildSixSafeSlides() {
        val stories = RecapStoryModel.build(RecapAggregates())
        assertEquals(RecapSlideKind.entries.toList(), stories.map { it.kind })
        assertTrue(stories.all { it.tracksPlayed == 0 && it.totalMinutes == 0L && it.diversityRatio == 0.0 })
        assertTrue(stories.all { it.personality == ListeningPersonality.NEW_LISTENER })
        assertTrue(stories.all { it.topTracks.isEmpty() && it.topArtists.isEmpty() && it.artworkUrl == null })
    }
    @Test fun smallSqlDatasetUsesActualDurationsNotEstimatedTrackLength() {
        val aggregates = RecapAggregates(HistoryTotals(2, 180_000), listOf(HistorySongCount("song", "Song", "Artist", "cover", 2)),
            listOf(HistoryArtistCount("Artist", 2, "artist-cover")), 8, 1, mapOf("song" to 180_000))
        val stories = RecapStoryModel.build(aggregates, RecapPeriod.WEEK)
        assertEquals(6, stories.size)
        assertTrue(stories.all { it.totalMinutes == 3L && it.tracksPlayed == 2 && it.period == RecapPeriod.WEEK })
        assertEquals(3L, stories[1].topTracks.single().minutes)
        assertEquals("artist-cover", stories[3].artworkUrl)
        assertEquals(ListeningPersonality.EARLY_BIRD, stories[4].personality)
    }
    @Test fun richSqlAggregatesProduceTopFiveWithoutChangingInputOrder() {
        val songs = (1..10).map { HistorySongCount("$it", "Song $it", "Artist $it", null, 101 - it) }
        val artists = (1..5).map { HistoryArtistCount("Artist $it", 100 - it, null) }
        val stories = RecapStoryModel.build(RecapAggregates(HistoryTotals(1000, 7_200_000), songs, artists, 23, 800))
        assertEquals(listOf("1", "2", "3", "4", "5"), stories[2].topTracks.map { it.id })
        assertEquals(5, stories[3].topArtists.size)
        assertEquals(120L, stories.first().totalMinutes)
        assertEquals(0.8, stories[4].diversityRatio, 0.0001)
        assertEquals(ListeningPersonality.EXPLORER, stories[4].personality)
        assertEquals(10, songs.size)
    }
    @Test fun summarySavesTenRankedSongsIndependentlyOfTheFiveVisibleRows() {
        val songs = (1..14).map { HistorySongCount("$it", "Song $it", "Artist $it", null, 20 - it) }
        val stories = RecapStoryModel.build(RecapAggregates(topTracks = songs))
        assertEquals(6, stories.size)
        assertTrue(stories.all { it.topTracks.size == 5 })
        val summary = stories.single { it.kind == RecapSlideKind.SUMMARY }
        assertEquals(songs.take(10).map { it.songId }, summary.playlistTracks.map { it.id })
        assertThrows(UnsupportedOperationException::class.java) { (summary.playlistTracks as MutableList).clear() }
        val short = RecapStoryModel.build(RecapAggregates(topTracks = songs.take(2))).last()
        assertEquals(short.topTracks, short.playlistTracks)
    }

    @Test fun combinedSaveCompletesOtherDestinationsAndRetriesOnlyFailures() = runBlocking {
        val all = RecapDestination.entries.toSet()
        for (failed in all) {
            val completed = saveRecapDestinations(all, emptySet()) { if (it == failed) error("failed") }
            assertEquals(all - failed, completed)
            val retry = mutableListOf<RecapDestination>()
            assertEquals(all, saveRecapDestinations(all, completed) { retry += it })
            assertEquals(listOf(failed), retry)
        }
    }

    @Test fun localSaveNeverAttemptsExternalDestinationsAndCancellationStopsTheBatch() {
        val attempts = mutableListOf<RecapDestination>()
        val local = setOf(RecapDestination.DEVICE)
        runBlocking {
            val saved = saveRecapDestinations(local, emptySet()) { attempts += it; error("disk full") }
            val pending = local - saved
            saveRecapDestinations(pending, saved) { attempts += it }
        }
        assertEquals(listOf(RecapDestination.DEVICE, RecapDestination.DEVICE), attempts)
        assertThrows(CancellationException::class.java) {
            runBlocking { saveRecapDestinations(RecapDestination.entries.toSet(), emptySet()) { throw CancellationException() } }
        }
    }
    @Test fun slidesAreDefensivelyCopiedAndUnmodifiable() {
        val input = mutableListOf(HistorySongCount("1", "Song", "Artist", null, 1))
        val slides = RecapStoryModel.build(RecapAggregates(topTracks = input))
        input.clear()
        assertEquals(1, slides[0].topTracks.size)
        assertThrows(UnsupportedOperationException::class.java) { (slides as MutableList).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (slides[0].topTracks as MutableList).clear() }
    }
    @Test fun negativeTotalsAndInvalidHoursAreSanitized() {
        val slide = RecapStoryModel.build(RecapAggregates(totals = HistoryTotals(-1, -1), peakHour = 99, distinctTrackCount = -1)).first()
        assertEquals(0, slide.tracksPlayed)
        assertEquals(0L, slide.totalMinutes)
        assertNull(slide.peakHour)
        assertEquals(0.0, slide.diversityRatio, 0.0)
    }
    @Test fun diversityIsBoundedForInconsistentSnapshots() {
        val slide = RecapStoryModel.build(RecapAggregates(totals = HistoryTotals(2, 0), distinctTrackCount = 10)).first()
        assertEquals(1.0, slide.diversityRatio, 0.0)
    }
    @Test fun personalityClassificationCoversEveryBranch() {
        assertEquals(ListeningPersonality.NEW_LISTENER, RecapStoryModel.classify(0, 23, 1.0))
        assertEquals(ListeningPersonality.EXPLORER, RecapStoryModel.classify(10, 23, 0.7))
        assertEquals(ListeningPersonality.NIGHT_OWL, RecapStoryModel.classify(10, 0, 0.5))
        assertEquals(ListeningPersonality.NIGHT_OWL, RecapStoryModel.classify(10, 22, 0.5))
        assertEquals(ListeningPersonality.EARLY_BIRD, RecapStoryModel.classify(10, 5, 0.5))
        assertEquals(ListeningPersonality.EARLY_BIRD, RecapStoryModel.classify(10, 9, 0.5))
        assertEquals(ListeningPersonality.LOYAL_FAN, RecapStoryModel.classify(10, 12, 0.2))
        assertEquals(ListeningPersonality.DAYDREAMER, RecapStoryModel.classify(10, 12, 0.5))
        assertEquals(ListeningPersonality.DAYDREAMER, RecapStoryModel.classify(1, null, 1.0))
    }
    @Test fun rollingPeriodsUseExactElapsedWindowsAndNeverGoBeforeEpoch() {
        val now = 1_800_000_000_000L
        assertEquals(now - 7 * 86_400_000L, RecapPeriod.WEEK.startMs(now))
        assertEquals(now - 30 * 86_400_000L, RecapPeriod.MONTH.startMs(now))
        assertEquals(0L, RecapPeriod.ALL_TIME.startMs(now))
        assertEquals(0L, RecapPeriod.WEEK.startMs(100))
    }
    @Test fun thisYearUsesLocalCalendarBoundaryIncludingLeapYear() {
        val zone = TimeZone.getTimeZone("America/New_York")
        val calendar = Calendar.getInstance(zone).apply { clear(); set(2024, Calendar.FEBRUARY, 29, 12, 30, 0) }
        val start = RecapPeriod.YEAR.startMs(calendar.timeInMillis, zone)
        val boundary = Calendar.getInstance(zone).apply { timeInMillis = start }
        assertEquals(2024, boundary.get(Calendar.YEAR))
        assertEquals(Calendar.JANUARY, boundary.get(Calendar.MONTH))
        assertEquals(1, boundary.get(Calendar.DAY_OF_MONTH))
        assertEquals(0, boundary.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, boundary.get(Calendar.MINUTE))
        assertEquals(0, boundary.get(Calendar.MILLISECOND))
    }
}
