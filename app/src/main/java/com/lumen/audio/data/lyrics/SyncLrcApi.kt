package com.lumen.audio.data.lyrics

import retrofit2.Call
import retrofit2.http.GET
import retrofit2.http.Query

interface SyncLrcApi {
    @GET("/lyrics")
    fun getLyrics(
        @Query("track") track: String,
        @Query("artist") artist: String,
        @Query("album") album: String?,
        @Query("duration") duration: Int?, // duration in seconds
        @Query("type") type: String? = null
    ): Call<SyncLrcResponse>
}
