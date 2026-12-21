package com.lumen.audio.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumen.audio.data.lastfm.LastFmPeriod
import com.lumen.audio.data.lastfm.LastFmRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LastFmViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = LastFmRepository.getInstance(application)
    val isLoggedIn = repository.isLoggedIn
    val username = repository.username
    val avatarUrl = repository.avatarUrl
    val scrobbleCount = repository.scrobbleCount
    val recentTracks = repository.recentTracks
    val lovedTracks = repository.lovedTracks
    val topTracks = repository.topTracks
    val topTracksPeriod = repository.topTracksPeriod
    val pendingScrobblesCount = repository.pendingScrobblesCount
    val isScrobblingEnabled = repository.isScrobblingEnabled
    val isNowPlayingEnabled = repository.isNowPlayingEnabled
    val isSyncLovedTracks = repository.isSyncLovedTracks
    val isWifiOnly = repository.isWifiOnly
    val thresholdPercent = repository.thresholdPercent
    private val tab = MutableStateFlow(0)
    val selectedTab = tab.asStateFlow()
    val isLoading = repository.isLoading
    val errorMessage = repository.errorMessage
    val hasApiCredentials = repository.hasApiCredentials

    init { refreshAll() }

    fun saveCustomApiCredentials(apiKey: String, apiSecret: String) = viewModelScope.launch { repository.saveCustomApiCredentials(apiKey, apiSecret) }
    fun getCustomApiKey() = repository.getCustomApiKey()
    fun getCustomApiSecret() = repository.getCustomApiSecret()
    fun getAuthUrl() = repository.getAuthUrl()
    fun loginWithToken(token: String) = viewModelScope.launch { repository.loginWithToken(token) }
    fun loginWithCredentials(username: String, password: String) = viewModelScope.launch { repository.loginWithCredentials(username, password) }
    fun loginWithSessionKey(sessionKey: String) = viewModelScope.launch { repository.loginWithSessionKey(sessionKey) }
    fun flushPendingScrobbles() = viewModelScope.launch { repository.flushPendingScrobbles() }
    fun refreshAll() = viewModelScope.launch { repository.refreshAll() }
    fun setLoved(track: com.lumen.audio.data.lastfm.LastFmTrack, value: Boolean) =
        viewModelScope.launch { repository.setLoved(track, value) }

    fun refreshLovedTracks() = viewModelScope.launch { repository.refreshLovedTracks() }
    fun refreshRecentTracks() = viewModelScope.launch { repository.refreshRecentTracks() }
    fun refreshTopTracks() = viewModelScope.launch { repository.refreshTopTracks() }
    fun refreshUserInfo() = viewModelScope.launch { repository.refreshUserInfo() }
    fun logout() = viewModelScope.launch { repository.logout() }
    fun setScrobblingEnabled(value: Boolean) = repository.setScrobblingEnabled(value)
    fun setNowPlayingEnabled(value: Boolean) = repository.setNowPlayingEnabled(value)
    fun setSyncLovedTracks(value: Boolean) = repository.setSyncLovedTracks(value)
    fun setWifiOnly(value: Boolean) = repository.setWifiOnly(value)
    fun setThresholdPercent(value: Int) = repository.setThresholdPercent(value)
    fun setTopTracksPeriod(value: LastFmPeriod) = repository.setTopTracksPeriod(value)
    fun setSelectedTab(value: Int) { tab.value = value.coerceIn(0, 2) }
    fun clearError() = repository.clearError()
}
