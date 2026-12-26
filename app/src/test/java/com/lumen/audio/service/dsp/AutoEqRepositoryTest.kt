package com.lumen.audio.service.dsp

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutoEqRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val profile = "Preamp: -3.0 dB\nFilter 1: ON PK Fc 1000 Hz Gain 2.3 dB Q 1.25"
    private val index = "* [Studio One](./example/over-ear/Studio%20One)"

    @Test fun loadsAllBundledProfilesWithoutNetwork() {
        val file = listOf(File("src/main/assets/autoeq_profiles.json"), File("app/src/main/assets/autoeq_profiles.json")).first { it.isFile }
        val builtIn = AutoEqRepository.bundled(file.readText())
        assertEquals(34, builtIn.size)
        val repository = AutoEqRepository(folder.root) { _, _ -> error("offline") }
        assertTrue(repository.index(true).entries.isEmpty())
        assertTrue(builtIn.all { repository.profile(it, true)?.mode == EqMode.PARAMETRIC })
    }

    @Test fun expiresAfterOneDayValidatesETagAndRetainsGoodIndexOnFailure() {
        var now = 1_800_000_000_000L
        var count = 0
        val repository = AutoEqRepository(folder.root, { now }) { _, etag ->
            when (++count) {
                1 -> { assertNull(etag); AutoEqResponse(200, index, "abc") }
                2 -> { assertEquals("abc", etag); AutoEqResponse(304, "") }
                3 -> AutoEqResponse(200, "broken")
                else -> throw IOException("offline")
            }
        }
        val first = repository.index(false)
        assertEquals("Studio One", first.entries.single().name)
        now += AutoEqRepository.TTL - 1
        assertEquals(first, repository.index(false))
        assertEquals(1, count)
        now++
        assertEquals(first, repository.index(false))
        assertEquals(2, count)
        now += AutoEqRepository.TTL
        repeat(2) { assertEquals(first.copy(stale = true), repository.index(false)) }
        assertEquals(first.copy(stale = true), repository.index(true))
        assertEquals(4, count)
    }

    @Test fun savesValidProfilesForOfflineReuse() {
        val entry = AutoEqRepository.parseIndex(index).single()
        val repository = AutoEqRepository(folder.root) { url, _ ->
            assertTrue(url.endsWith("Studio%20One/Studio%20One%20ParametricEQ.txt"))
            AutoEqResponse(200, profile)
        }
        assertNull(repository.profile(entry, true))
        val online = repository.profile(entry, false)
        assertEquals(2.3f, online!!.bandGainsDb.first(), 0f)
        assertEquals(online, repository.profile(entry, true))
    }

    @Test fun parsesGraphicCurvesAndRejectsMalformedOrOversizedBanks() {
        val graphic = AutoEqRepository.parseText("GraphicEQ: 20 -4; 1000 0; 20000 1", "Curve")!!
        assertEquals(EqMode.GRAPHIC_20, graphic.mode)
        assertEquals(0f, graphic.bandGainsDb[5], 0.00001f)
        for (value in listOf("", profile + "\nFilter 2: broken", profile.replace("2.3", "NaN"),
            profile.replace("1000", "-50"), "GraphicEQ: 20 2; 20 1", "GraphicEQ: 20 2; 30 NaN",
            List(11) { profile.substringAfter('\n') }.joinToString("\n"))) {
            assertNull(AutoEqRepository.parseText(value, "Bad"))
        }
    }
}
