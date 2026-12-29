package com.codetrio.spatialflow.ui.settings.sourcepool

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.data.sourcepool.SourceCategoryStatus
import com.codetrio.spatialflow.data.sourcepool.SourcePoolAccountManager
import com.codetrio.spatialflow.data.sourcepool.SourcePoolAccounts
import com.codetrio.spatialflow.data.sourcepool.SourcePoolClient
import com.codetrio.spatialflow.data.sourcepool.SourcePoolPolicy
import com.codetrio.spatialflow.data.sourcepool.SourcePoolSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface SourcePoolUiState {
    object Loading : SourcePoolUiState
    data class Success(
        val summary: SourcePoolSummary,
        val categories: List<SourceCategoryStatus>,
        val isKeyConfigured: Boolean = false,
        val isRefreshing: Boolean = false,
        val lastFetchTimeMs: Long = System.currentTimeMillis(),
        val errorMessage: String? = null
    ) : SourcePoolUiState
    data class Error(val message: String) : SourcePoolUiState
}

class SourcePoolViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow<SourcePoolUiState>(SourcePoolUiState.Loading)
    val uiState: StateFlow<SourcePoolUiState> = _uiState.asStateFlow()

    val isQuotaExceeded: StateFlow<Boolean> = com.codetrio.spatialflow.util.QualityModeSelector.dailyQuotaExceededFlow

    internal val personalTokenGateway = SourcePoolPolicy.gateway.takeUnless { SourcePoolPolicy.hasDirectAccess }
    internal data class PersonalTokenState(
        val isSaved: Boolean = false,
        val isBusy: Boolean = true,
        @StringRes val message: Int? = null
    )

    private val _personalToken = MutableStateFlow(PersonalTokenState())
    internal val personalToken = _personalToken.asStateFlow()

    init {
        if (personalTokenGateway != null) viewModelScope.launch {
            val hasToken = withContext(Dispatchers.IO) {
                SourcePoolAccounts.hasPersonalToken(getApplication<Application>())
            }
            _personalToken.value = PersonalTokenState(isSaved = hasToken, isBusy = false)
        }
        loadData(isInitial = true)
    }

    internal fun replacePersonalToken(token: String?) {
        if (personalTokenGateway == null || _personalToken.value.isBusy) return
        val value = token?.trim()
        if (value != null && (value.isEmpty() || value.any { it !in '!'..'~' })) return
        _personalToken.value = _personalToken.value.copy(isBusy = true, message = null)
        viewModelScope.launch {
            val context = getApplication<Application>()
            try {
                SourcePoolAccounts.replacePersonalToken(context, value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _personalToken.value = _personalToken.value.copy(
                    isBusy = false, message = R.string.source_pool_token_store_error
                )
                return@launch
            }

            val message = try {
                when {
                    value == null -> R.string.source_pool_token_removed
                    !SourcePoolPolicy.enabled(context) -> R.string.source_pool_token_saved_disabled
                    SourcePoolAccountManager.refreshIfNeeded(context, force = true) -> R.string.source_pool_token_connected
                    else -> R.string.source_pool_token_saved_unavailable
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                R.string.source_pool_token_saved_unavailable
            }
            _personalToken.value = PersonalTokenState(isSaved = value != null, isBusy = false, message = message)
        }
    }

    fun refresh() {
        val current = _uiState.value
        if (current is SourcePoolUiState.Success) {
            _uiState.value = current.copy(isRefreshing = true, errorMessage = null)
        }
        loadData(isInitial = false)
    }

    private fun loadData(isInitial: Boolean) {
        viewModelScope.launch {
            if (isInitial && _uiState.value !is SourcePoolUiState.Success) {
                _uiState.value = SourcePoolUiState.Loading
            }

            val context = getApplication<Application>()
            withContext(Dispatchers.IO) {
                com.codetrio.spatialflow.util.QualityModeSelector.init(context)
                com.codetrio.spatialflow.util.QualityModeSelector.isDailyLosslessQuotaExceeded(context)
            }
            val statusResult = SourcePoolClient.fetchStatus(context)

            statusResult.onSuccess { statusResp ->
                val summary = SourcePoolClient.computeSummary(statusResp)
                _uiState.value = SourcePoolUiState.Success(
                    summary = summary,
                    categories = statusResp.resolvedCategories(),
                    isKeyConfigured = com.codetrio.spatialflow.BuildConfig.SOURCE_POOL_KEY.isNotBlank(),
                    isRefreshing = false,
                    lastFetchTimeMs = System.currentTimeMillis(),
                    errorMessage = null
                )
            }.onFailure { error ->
                val prev = _uiState.value as? SourcePoolUiState.Success
                if (prev != null) {
                    _uiState.value = prev.copy(
                        isRefreshing = false,
                        errorMessage = error.message ?: "Failed to connect to gateway"
                    )
                } else {
                    // Graceful fallback dashboard instead of an empty black screen
                    val fallbackSummary = SourcePoolSummary(
                        totalEntries = 0,
                        totalAlive = 0,
                        totalPremium = 0,
                        totalDead = 0,
                        totalPending = 0,
                        averageUptimePct = null,
                        overallHealth = com.codetrio.spatialflow.data.sourcepool.HealthVerdict.DEGRADED,
                        lastGeneratedAt = null
                    )
                    _uiState.value = SourcePoolUiState.Success(
                        summary = fallbackSummary,
                        categories = emptyList(),
                        isKeyConfigured = false,
                        isRefreshing = false,
                        lastFetchTimeMs = System.currentTimeMillis(),
                        errorMessage = error.message ?: "Failed to connect to gateway"
                    )
                }
            }
        }
    }
}
