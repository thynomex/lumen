package com.lumen.audio.ui.player

import com.lumen.audio.service.dsp.MemoryPreferences
import com.lumen.audio.ui.canvas.CanvasTransitionStyle
import org.junit.Assert.*
import org.junit.Test

class PlayerAppearancePrefsTest {
    @Test fun backgroundStylesRoundTrip() {
        val prefs = MemoryPreferences()
        for (style in NowPlayingBackgroundStyle.entries) {
            assertEquals(style.name, style.toPreference())
            assertEquals(style, NowPlayingBackgroundStyle.fromPreference(style.toPreference()))
            style.persist(prefs.api)
            assertEquals(style, NowPlayingBackgroundStyle.load(prefs.api))
            assertEquals(style, PlayerAppearancePrefs.load(prefs.api).backgroundStyle)
        }
    }

    @Test fun seekbarStylesRoundTrip() {
        val prefs = MemoryPreferences()
        for (style in SeekbarStyle.entries) {
            assertEquals(style.name, style.toPreference())
            assertEquals(style, SeekbarStyle.fromPreference(style.toPreference()))
            style.persist(prefs.api)
            assertEquals(style, SeekbarStyle.load(prefs.api))
            assertEquals(style, PlayerAppearancePrefs.load(prefs.api).seekbarStyle)
        }
    }

    @Test fun miniPlayerThemesRoundTrip() {
        val prefs = MemoryPreferences()
        for (style in MiniPlayerTheme.entries) {
            assertEquals(style.name, style.toPreference())
            assertEquals(style, MiniPlayerTheme.fromPreference(style.toPreference()))
            style.persist(prefs.api)
            assertEquals(style, MiniPlayerTheme.load(prefs.api))
            assertEquals(style, PlayerAppearancePrefs.load(prefs.api).miniPlayerTheme)
        }
    }

    @Test fun playerThemesRoundTrip() {
        val prefs = MemoryPreferences()
        for (style in PlayerThemeStyle.entries) {
            assertEquals(style.name, style.toPreference())
            assertEquals(style, PlayerThemeStyle.fromPreference(style.toPreference()))
            style.persist(prefs.api)
            assertEquals(style, PlayerThemeStyle.load(prefs.api))
            assertEquals(style, PlayerAppearancePrefs.load(prefs.api).playerTheme)
        }
    }

    @Test fun allDefaultsMatchSettingsContract() {
        val actual = PlayerAppearancePrefs.fromValues { null }
        assertEquals(PlayerAppearanceState(), actual)
        assertEquals(NowPlayingBackgroundStyle.CANVAS, actual.backgroundStyle)
        assertEquals(SeekbarStyle.APPLE, actual.seekbarStyle)
        assertEquals(MiniPlayerTheme.DYNAMIC, actual.miniPlayerTheme)
        assertEquals(PlayerThemeStyle.STANDARD, actual.playerTheme)
        assertTrue(actual.swipeToSkipEnabled)
        assertTrue(actual.expressiveShapeMorph)
        assertFalse(actual.allInOneLiquidGlass)
        assertFalse(actual.forceHighRefreshRate)
    }

    @Test fun malformedEnumStringsFallBackWithoutNormalization() {
        for (bad in listOf(null, "", "unknown", "wavy", " WAVY", "CANVAS ", "null")) {
            assertEquals(NowPlayingBackgroundStyle.CANVAS, NowPlayingBackgroundStyle.fromPreference(bad))
            assertEquals(if (bad == null) SeekbarStyle.APPLE else SeekbarStyle.WAVY, SeekbarStyle.fromPreference(bad))
            assertEquals(MiniPlayerTheme.DYNAMIC, MiniPlayerTheme.fromPreference(bad))
            assertEquals(PlayerThemeStyle.STANDARD, PlayerThemeStyle.fromPreference(bad))
        }
    }

    @Test fun corruptedPreferenceTypesFallBack() {
        for (bad in listOf(12, 1.5f, true, setOf("WAVY"))) {
            val prefs = MemoryPreferences()
            prefs.values[NowPlayingBackgroundStyle.PREFERENCE_KEY] = bad
            prefs.values[SeekbarStyle.PREFERENCE_KEY] = bad
            prefs.values[MiniPlayerTheme.PREFERENCE_KEY] = bad
            prefs.values[PlayerThemeStyle.PREFERENCE_KEY] = bad
            assertEquals(PlayerAppearanceState(), PlayerAppearancePrefs.load(prefs.api))
            assertEquals(NowPlayingBackgroundStyle.CANVAS, NowPlayingBackgroundStyle.load(prefs.api))
            assertEquals(SeekbarStyle.APPLE, SeekbarStyle.load(prefs.api))
            assertEquals(MiniPlayerTheme.DYNAMIC, MiniPlayerTheme.load(prefs.api))
            assertEquals(PlayerThemeStyle.STANDARD, PlayerThemeStyle.load(prefs.api))
        }
    }

    @Test fun allBooleanPreferencesAcceptStoredBooleans() {
        for (enabled in listOf(false, true)) {
            val state = PlayerAppearancePrefs.fromValues { enabled }
            assertEquals(enabled, state.swipeToSkipEnabled)
            assertEquals(enabled, state.allInOneLiquidGlass)
            assertEquals(enabled, state.expressiveShapeMorph)
            assertEquals(enabled, state.forceHighRefreshRate)
        }
    }

    @Test fun allBooleanPreferencesAcceptStrictStrings() {
        for (enabled in listOf(false, true)) {
            val state = PlayerAppearancePrefs.fromValues { enabled.toString() }
            assertEquals(enabled, state.swipeToSkipEnabled)
            assertEquals(enabled, state.allInOneLiquidGlass)
            assertEquals(enabled, state.expressiveShapeMorph)
            assertEquals(enabled, state.forceHighRefreshRate)
        }
    }

    @Test fun malformedBooleansUseIndividualDefaults() {
        for (bad in listOf(null, "", "TRUE", "False", "1", "yes", 0, 1, 0.5f)) {
            assertEquals(PlayerAppearanceState(), PlayerAppearancePrefs.fromValues { key ->
                when (key) {
                    PlayerAppearancePrefs.SWIPE_TO_SKIP, PlayerAppearancePrefs.ARTWORK_SWIPE_GESTURES,
                    PlayerAppearancePrefs.ALL_IN_ONE_LIQUID_GLASS, PlayerAppearancePrefs.EXPRESSIVE_SHAPE_MORPH,
                    PlayerAppearancePrefs.FORCE_HIGH_REFRESH_RATE -> bad
                    else -> null
                }
            })
        }
    }

    @Test fun settingsKeysAreStableAndDistinct() {
        val keys = listOf(NowPlayingBackgroundStyle.PREFERENCE_KEY, SeekbarStyle.PREFERENCE_KEY,
            MiniPlayerTheme.PREFERENCE_KEY, PlayerThemeStyle.PREFERENCE_KEY,
            PlayerAppearancePrefs.SWIPE_TO_SKIP, PlayerAppearancePrefs.ALL_IN_ONE_LIQUID_GLASS,
            PlayerAppearancePrefs.EXPRESSIVE_SHAPE_MORPH, PlayerAppearancePrefs.FORCE_HIGH_REFRESH_RATE,
            CanvasTransitionStyle.PREFERENCE_KEY)
        assertEquals(listOf("now_playing_background_v2", "seekbar_style", "mini_player_theme", "player_theme",
            "swipe_to_skip", "all_in_one_liquid_glass", "expressive_shape_morph", "force_high_refresh_rate",
            "canvas_transition_style"), keys)
        assertEquals(keys.size, keys.toSet().size)
        assertEquals("AppSettings", PlayerAppearancePrefs.PREFERENCES_NAME)
    }

    @Test fun unrelatedPreferencesHaveNoEffect() {
        val prefs = MemoryPreferences()
        prefs.values["now_playing_background"] = "SOLID"
        prefs.values["bass_boost"] = 7f
        assertEquals(PlayerAppearanceState(), PlayerAppearancePrefs.load(prefs.api))
        SeekbarStyle.MINIMAL.persist(prefs.api)
        assertEquals(7f, prefs.values["bass_boost"])
    }

    @Test fun newSnapshotsReflectEditsAndRemoval() {
        val values = mutableMapOf<String, Any?>()
        val before = PlayerAppearancePrefs.fromValues(values::get)
        values[SeekbarStyle.PREFERENCE_KEY] = "CLASSIC"
        values[PlayerAppearancePrefs.SWIPE_TO_SKIP] = false
        assertEquals(SeekbarStyle.CLASSIC, PlayerAppearancePrefs.fromValues(values::get).seekbarStyle)
        assertFalse(PlayerAppearancePrefs.fromValues(values::get).swipeToSkipEnabled)
        assertEquals(SeekbarStyle.APPLE, before.seekbarStyle)
        values.clear()
        assertEquals(before, PlayerAppearancePrefs.fromValues(values::get))
    }

    @Test fun shuffleIsTheDefaultOnlyWhenBothArtworkKeysAreAbsent() {
        val prefs = MemoryPreferences()
        fun assertStyle(style: CanvasTransitionStyle) {
            assertEquals(style, CanvasTransitionStyle.load(prefs.api))
            assertEquals(style, PlayerAppearancePrefs.load(prefs.api).canvasTransitionStyle)
        }
        assertStyle(CanvasTransitionStyle.SHUFFLE)
        prefs.values["artwork_transition"] = "flip"
        assertStyle(CanvasTransitionStyle.FLIP)
        CanvasTransitionStyle.CROSSFADE.persist(prefs.api)
        assertStyle(CanvasTransitionStyle.CROSSFADE)
    }

    @Test fun canvasTransitionPreferenceIsPartOfEachSnapshot() {
        for (style in CanvasTransitionStyle.entries) {
            val prefs = MemoryPreferences()
            style.persist(prefs.api)
            assertEquals(style, PlayerAppearancePrefs.load(prefs.api).canvasTransitionStyle)
        }
        assertEquals(CanvasTransitionStyle.CROSSFADE,
            PlayerAppearancePrefs.fromValues { "broken" }.canvasTransitionStyle)
    }

    @Test fun liquidGlassOverridesBothPlayerThemes() {
        for (player in PlayerThemeStyle.entries) for (mini in MiniPlayerTheme.entries) {
            val state = PlayerAppearanceState(playerTheme = player, miniPlayerTheme = mini, allInOneLiquidGlass = true)
            assertTrue(state.useGlassPlayer)
            assertTrue(state.useGlassMiniPlayer)
        }
    }

    @Test fun glassOverridesStayIndependentWhenGlobalOptionIsOff() {
        for (player in PlayerThemeStyle.entries) for (mini in MiniPlayerTheme.entries) {
            val state = PlayerAppearanceState(playerTheme = player, miniPlayerTheme = mini)
            assertEquals(player == PlayerThemeStyle.GLASS, state.useGlassPlayer)
            assertEquals(mini == MiniPlayerTheme.GLASS, state.useGlassMiniPlayer)
        }
    }

    @Test fun swipesBelowThresholdDoNothing() {
        for (density in listOf(0.75f, 1f, 1.5f, 2f, 3.5f)) {
            for (offset in listOf(0f, 79.99f, -79.99f)) {
                assertEquals(MiniPlayerSwipeAction.NONE, MiniPlayerSwipe.action(offset * density, density))
            }
        }
    }

    @Test fun thresholdAndBeyondSkipInBothDirectionsAtEveryDensity() {
        for (density in listOf(0.75f, 1f, 1.5f, 2f, 3.5f)) {
            for (offset in listOf(80f, 80.01f, 400f)) {
                assertEquals(MiniPlayerSwipeAction.PREVIOUS, MiniPlayerSwipe.action(offset * density, density))
                assertEquals(MiniPlayerSwipeAction.NEXT, MiniPlayerSwipe.action(-offset * density, density))
            }
        }
    }

    @Test fun invalidSwipeInputsNeverSkip() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(MiniPlayerSwipeAction.NONE, MiniPlayerSwipe.action(bad, 1f))
            assertEquals(MiniPlayerSwipeAction.NONE, MiniPlayerSwipe.action(1000f, bad))
        }
        assertEquals(MiniPlayerSwipeAction.NONE, MiniPlayerSwipe.action(1000f, 0f))
        assertEquals(MiniPlayerSwipeAction.NONE, MiniPlayerSwipe.action(1000f, -1f))
    }

    @Test fun pageOffsetsAreContinuousAcrossPagerCurrentPageChanges() {
        for (page in 2..4) {
            assertEquals(ArtworkPageTransition.offset(3, page, 0.5f),
                ArtworkPageTransition.offset(4, page, -0.5f), 0f)
        }
        assertEquals(-0.75f, ArtworkPageTransition.offset(3, 4, 0.25f), 0f)
        assertEquals(0.25f, ArtworkPageTransition.offset(3, 3, 0.25f), 0f)
        assertEquals(0f, ArtworkPageTransition.offset(0, 1, Float.NaN), 0f)
    }

    @Test fun allTransitionsHaveIdentityAtCenteredPage() {
        for (style in CanvasTransitionStyle.entries) {
            assertEquals(1f, ArtworkPageTransition.alpha(style, 0f), 0f)
            assertEquals(0f, ArtworkPageTransition.translation(style, 0f), 0f)
            assertEquals(0f, ArtworkPageTransition.rotation(style, 0f), 0f)
            assertEquals(1f, ArtworkPageTransition.scale(style, 0f), 0f)
        }
    }

    @Test fun crossfadeCancelsPagerSlideAndHasComplementaryOpacity() {
        for (frame in 0..100) {
            val fraction = frame / 100f
            assertEquals(1f, ArtworkPageTransition.alpha(CanvasTransitionStyle.CROSSFADE, fraction) +
                ArtworkPageTransition.alpha(CanvasTransitionStyle.CROSSFADE, fraction - 1f), 1e-6f)
            assertEquals(fraction, ArtworkPageTransition.translation(CanvasTransitionStyle.CROSSFADE, fraction), 0f)
        }
    }

    @Test fun pushKeepsNativePagerSlide() {
        for (offset in listOf(-1f, -0.5f, 0f, 0.5f, 1f)) {
            assertEquals(0f, ArtworkPageTransition.translation(CanvasTransitionStyle.PUSH, offset), 0f)
            assertEquals(1f, ArtworkPageTransition.alpha(CanvasTransitionStyle.PUSH, offset), 0f)
        }
    }

    @Test fun slideRestoresLegacyArtworkParallax() {
        val style = PlayerAppearancePrefs.fromValues(mapOf("artwork_transition" to "slide")::get).canvasTransitionStyle
        assertEquals(CanvasTransitionStyle.SLIDE, style)
        assertEquals(0.72f, ArtworkPageTransition.scale(style, 1f), 1e-6f)
        assertEquals(0.2f, ArtworkPageTransition.translation(style, 1f), 1e-6f)
        assertEquals(20f, ArtworkPageTransition.rotation(style, -1f), 1e-6f)
        assertEquals(0.55f, ArtworkPageTransition.alpha(style, 1f), 1e-6f)
    }

    @Test fun legacyMiniPlayerThemesRestoreBothMaterialAndOptics() {
        assertEquals(MiniPlayerTheme.STANDARD, MiniPlayerTheme.fromPreference("static"))
        assertEquals(MiniPlayerTheme.GLASS, MiniPlayerTheme.fromPreference("liquid"))
        assertEquals(MiniPlayerTheme.GLASS, MiniPlayerTheme.fromPreference("blur"))
        assertEquals("off", PlayerAppearancePrefs.legacyGlassQuality("static"))
        assertEquals("liquid", PlayerAppearancePrefs.legacyGlassQuality("liquid"))
        assertEquals("balanced", PlayerAppearancePrefs.legacyGlassQuality("blur"))
    }

    @Test fun shuffleMirrorsRotationTranslationAndScale() {
        for (frame in 0..100) {
            val offset = frame / 100f
            val style = CanvasTransitionStyle.SHUFFLE
            assertEquals(-ArtworkPageTransition.rotation(style, offset), ArtworkPageTransition.rotation(style, -offset), 0f)
            assertEquals(-ArtworkPageTransition.translation(style, offset), ArtworkPageTransition.translation(style, -offset), 0f)
            assertEquals(ArtworkPageTransition.scale(style, offset), ArtworkPageTransition.scale(style, -offset), 0f)
        }
        assertEquals(0.92f, ArtworkPageTransition.scale(CanvasTransitionStyle.SHUFFLE, 1f), 1e-6f)
    }

    @Test fun flipHidesBackFaces() {
        val style = CanvasTransitionStyle.FLIP
        assertEquals(1f, ArtworkPageTransition.alpha(style, 0.499f), 0f)
        assertEquals(0f, ArtworkPageTransition.alpha(style, 0.5f), 0f)
        assertEquals(0f, ArtworkPageTransition.alpha(style, -0.5f), 0f)
        assertEquals(-90f, ArtworkPageTransition.rotation(style, 0.5f), 0f)
        assertEquals(90f, ArtworkPageTransition.rotation(style, -0.5f), 0f)
    }

    @Test fun transformsAreFiniteAndBoundedForMalformedOffsets() {
        for (style in CanvasTransitionStyle.entries) {
            for (offset in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -10f, 10f)) {
                assertTrue(ArtworkPageTransition.alpha(style, offset) in 0f..1f)
                assertTrue(ArtworkPageTransition.translation(style, offset).isFinite())
                assertTrue(ArtworkPageTransition.rotation(style, offset).isFinite())
                val minScale = if (style == CanvasTransitionStyle.SLIDE) 0.72f else 0.92f
                assertTrue(ArtworkPageTransition.scale(style, offset) in minScale..1f)
            }
        }
    }
}
