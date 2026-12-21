package com.lumen.audio.ui.explore

import com.lumen.audio.data.innertube.HomeSection
import com.lumen.audio.data.innertube.SearchItem

internal enum class HomeSectionLayout { PERSONALIZED_MIX, SPEED_DIAL, DISCOVER, COMMUNITY, SONG_COLUMNS, CAROUSEL }

internal fun homeSectionLayout(section: HomeSection): HomeSectionLayout = when {
    section.title.contains("personalized mix", true) && section.items.size >= 5 -> HomeSectionLayout.PERSONALIZED_MIX
    section.title.contains("speed dial", true) -> HomeSectionLayout.SPEED_DIAL
    section.title.contains("daily discover", true) -> HomeSectionLayout.DISCOVER
    section.title.contains("community", true) -> HomeSectionLayout.COMMUNITY
    section.items.isNotEmpty() && section.items.all { it is SearchItem.Song } -> HomeSectionLayout.SONG_COLUMNS
    else -> HomeSectionLayout.CAROUSEL
}

internal fun prioritizeSpotify(preference: String?, youtubeConnected: Boolean, spotifyConnected: Boolean): Boolean =
    if (youtubeConnected != spotifyConnected) spotifyConnected else preference == "spotify"
