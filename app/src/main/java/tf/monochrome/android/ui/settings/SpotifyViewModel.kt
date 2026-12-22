package tf.monochrome.android.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tf.monochrome.android.data.db.dao.SpotifyDao
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.spotify.SpotifyAccount
import android.net.Uri
import tf.monochrome.android.data.spotify.SpotifyAuthManager
import tf.monochrome.android.data.spotify.SpotifyImportProgress
import tf.monochrome.android.data.spotify.SpotifyImportService
import tf.monochrome.android.data.spotify.SpotifySyncProgress
import tf.monochrome.android.data.spotify.SpotifySyncService
import javax.inject.Inject

/** What the Spotify section of Connections and the Library show. */
data class SpotifyUiState(
    val account: SpotifyAccount? = null,
    val clientId: String = "",
    val connecting: Boolean = false,
    val error: String? = null,
    val sync: SpotifySyncProgress = SpotifySyncProgress.Idle,
    val lastSyncAt: Long? = null,
    val syncedTracks: Int = 0,
    val matchedTracks: Int = 0,
    val syncedPlaylists: Int = 0,
    val importProgress: SpotifyImportProgress = SpotifyImportProgress.Idle,
)

@HiltViewModel
class SpotifyViewModel @Inject constructor(
    private val authManager: SpotifyAuthManager,
    private val syncService: SpotifySyncService,
    private val importService: SpotifyImportService,
    preferences: PreferencesManager,
    dao: SpotifyDao,
) : ViewModel() {

    val state: StateFlow<SpotifyUiState> = combine(
        authManager.account,
        authManager.clientId,
        authManager.isConnecting,
        authManager.errorMessage,
        syncService.progress,
        preferences.spotifyLastSyncAt,
        dao.trackCount(),
        dao.matchedTrackCount(),
        dao.playlistCount(),
        importService.progress,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        SpotifyUiState(
            account = values[0] as SpotifyAccount?,
            clientId = values[1] as String,
            connecting = values[2] as Boolean,
            error = values[3] as String?,
            sync = values[4] as SpotifySyncProgress,
            lastSyncAt = values[5] as Long?,
            syncedTracks = values[6] as Int,
            matchedTracks = values[7] as Int,
            syncedPlaylists = values[8] as Int,
            importProgress = values[9] as SpotifyImportProgress,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SpotifyUiState())

    /** This build's signing SHA-1 for the dashboard's Android section. */
    val signingSha1: String? get() = authManager.signingSha1()

    fun setClientId(clientId: String) = authManager.setClientId(clientId)

    fun connect(context: Context) = authManager.connect(context)

    fun syncNow() = syncService.syncNow()

    fun disconnect() {
        viewModelScope.launch { authManager.disconnect() }
    }

    fun forgetSyncedData() {
        viewModelScope.launch { authManager.forgetSyncedData() }
    }

    fun clearError() = authManager.clearError()

    /** One-shot export import: preview first, nothing written yet. */
    fun previewImport(uri: Uri) = importService.preview(uri)

    fun confirmImport() = importService.confirmImport()

    fun dismissImport() = importService.dismiss()
}
