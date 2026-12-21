package com.lumen.audio.data.innertube

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioPageTest {
    @Test fun radioContinuationPreservesTracksAndTheNextToken() {
        val response = JsonParser.parseString("""{"continuationContents":{"playlistPanelContinuation":{
          "contents":[{"playlistPanelVideoRenderer":{"videoId":"A1B2C3D4E5F","title":{"runs":[{"text":"Song"}]}}}],
          "continuations":[{"nextRadioContinuationData":{"continuation":"next-page"}}]
        }}}""").asJsonObject
        val page = InnerTubeParser.parseRadioPage(response)
        assertEquals("next-page", page.continuation)
        assertEquals("A1B2C3D4E5F", page.songs.single().videoId)
    }

    @Test fun radioPageFindsNestedPanelAndAutomixPlaylistEndpoint() {
        val response = JsonParser.parseString("""{"contents":{"nested":{"playlistPanelRenderer":{
          "contents":[{"playlistPanelVideoRenderer":{"videoId":"A1B2C3D4E5F","title":{"runs":[{"text":"Song"}]}}}],
          "continuations":[{"nextRadioContinuationData":{"continuation":"radio-next"}}]
        }},"automixPreviewVideoRenderer":{"content":"preview","watchPlaylistEndpoint":{
          "playlistId":"RDAMVMSEED","params":"automix-params"
        }}}}""").asJsonObject

        val page = InnerTubeParser.parseRadioPage(response)
        assertEquals("A1B2C3D4E5F", page.songs.single().videoId)
        assertEquals("radio-next", page.continuation)
        assertEquals("RDAMVMSEED", page.automixPlaylistId)
        assertEquals("automix-params", page.automixParams)
    }
}
