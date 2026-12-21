package com.opennote.canvas.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.LibraryApi
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.LibraryFolder
import com.opennote.canvas.core.LibrarySearchResult
import com.opennote.canvas.data.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UnifiedSearchUiState(
    val query: String = "",
    val notesLoading: Boolean = false,
    val notesSearched: Boolean = false,
    val notesError: String? = null,
    val notesResults: List<NoteSearchResult> = emptyList(),
    val libraryLoading: Boolean = false,
    val librarySearched: Boolean = false,
    val libraryError: String? = null,
    val libraryFolders: List<LibraryFolder> = emptyList(),
    val libraryFiles: List<LibraryFile> = emptyList(),
) {
    val libraryResultCount: Int get() = libraryFolders.size + libraryFiles.size
    val hasAnyResult: Boolean get() = notesResults.isNotEmpty() || libraryResultCount > 0
    val bothSettledEmpty: Boolean
        get() = notesSearched && !notesLoading && notesError == null && notesResults.isEmpty() &&
            librarySearched && !libraryLoading && libraryError == null && libraryResultCount == 0
}

/**
 * State for the unified "Search all" screen (plain class + Compose mutableStateOf + coroutines).
 * Notes are searched locally from the Canvas tree; Cloud Library is searched through core
 * [LibraryApi.search] with the current session token. Library failures are isolated to the Library
 * section; 401 triggers [onUnauthorized] (AppState.unpair). Requests are debounced (~300ms) and
 * stale responses (older generation) are discarded.
 */
class UnifiedSearchState(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val notesProvider: () -> List<CanvasNotebook>,
    private val session: SessionStore,
    private val onUnauthorized: () -> Unit,
    private val notesLimit: Int = UnifiedNoteSearch.DEFAULT_LIMIT,
    private val libraryLimit: Int = UnifiedNoteSearch.DEFAULT_LIMIT,
    private val debounceMs: Long = 300L,
    private val librarySearch: suspend (baseUrl: String, token: String, q: String, limit: Int) -> LibrarySearchResult =
        { baseUrl, token, q, limit -> LibraryApi.search(baseUrl, token, q, limit) },
) {
    var ui by mutableStateOf(UnifiedSearchUiState())
        private set

    private var debounceJob: Job? = null
    private var notesJob: Job? = null
    private var libraryJob: Job? = null
    private var generation = 0L
    private var disposed = false

    private fun update(transform: (UnifiedSearchUiState) -> UnifiedSearchUiState) {
        if (!disposed) ui = transform(ui)
    }

    private fun nextGeneration(): Long {
        debounceJob?.cancel()
        debounceJob = null
        notesJob?.cancel()
        notesJob = null
        libraryJob?.cancel()
        libraryJob = null
        generation++
        return generation
    }

    private fun loadingState(
        query: String,
        keepNotes: Boolean = false,
    ): UnifiedSearchUiState {
        val cur = ui
        return cur.copy(
            query = query,
            notesLoading = !keepNotes,
            notesSearched = if (keepNotes) cur.notesSearched else false,
            notesError = if (keepNotes) cur.notesError else null,
            notesResults = if (keepNotes) cur.notesResults else emptyList(),
            libraryLoading = true,
            librarySearched = false,
            libraryError = null,
            libraryFolders = emptyList(),
            libraryFiles = emptyList(),
        )
    }

    fun clear() {
        nextGeneration()
        update { UnifiedSearchUiState() }
    }

    fun onQueryChange(raw: String) {
        val gen = nextGeneration()
        if (raw.isBlank()) {
            update { UnifiedSearchUiState(query = raw) }
            return
        }
        update { loadingState(raw) }
        debounceJob = scope.launch {
            delay(debounceMs)
            runSearch(raw, gen)
        }
    }

    fun submitSearch() {
        val raw = ui.query
        val gen = nextGeneration()
        if (raw.isBlank()) {
            update { UnifiedSearchUiState(query = raw) }
            return
        }
        update { loadingState(raw) }
        launchSearches(raw, gen)
    }

    /** Retries only the Cloud Library block; existing Notes results stay visible. */
    fun retryLibrary() {
        val raw = ui.query
        if (raw.isBlank()) return
        val gen = nextGeneration()
        update { loadingState(raw, keepNotes = true) }
        launchLibrary(raw, gen)
    }

    private fun runSearch(raw: String, gen: Long) {
        if (gen != generation || raw.isBlank()) return
        launchSearches(raw, gen)
    }

    private fun launchSearches(raw: String, gen: Long) {
        val q = raw.trim()
        if (q.isEmpty()) return
        val tree = runCatching { notesProvider() }.getOrDefault(emptyList())
        notesJob = scope.launch {
            try {
                val results = withContext(io) { UnifiedNoteSearch.searchNotes(tree, q, notesLimit) }
                if (gen != generation) return@launch
                update {
                    it.copy(
                        notesLoading = false,
                        notesSearched = true,
                        notesError = null,
                        notesResults = results,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen != generation) return@launch
                update {
                    it.copy(
                        notesLoading = false,
                        notesSearched = true,
                        notesError = t.message?.takeIf { m -> m.isNotBlank() } ?: "Notes search failed",
                        notesResults = emptyList(),
                    )
                }
            }
        }
        launchLibrary(raw, gen)
    }

    private fun launchLibrary(raw: String, gen: Long) {
        val q = raw.trim()
        if (q.isEmpty()) return
        libraryJob = scope.launch {
            try {
                val base = session.baseUrl
                val token = session.token
                if (!session.paired || token.isBlank()) {
                    if (gen != generation) return@launch
                    update {
                        it.copy(
                            libraryLoading = false,
                            librarySearched = true,
                            libraryError = "Pair this device to search Cloud Library.",
                            libraryFolders = emptyList(),
                            libraryFiles = emptyList(),
                        )
                    }
                    return@launch
                }
                val result = withContext(io) { librarySearch(base, token, q, libraryLimit) }
                if (gen != generation) return@launch
                update {
                    it.copy(
                        libraryLoading = false,
                        librarySearched = true,
                        libraryError = null,
                        libraryFolders = result.folders,
                        libraryFiles = result.files,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                val unauthorized = e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401
                if (gen != generation) return@launch
                update {
                    it.copy(
                        libraryLoading = false,
                        librarySearched = true,
                        libraryError = if (unauthorized) {
                            "Session expired (401). Please pair again."
                        } else {
                            e.toLibraryMessage()
                        },
                        libraryFolders = emptyList(),
                        libraryFiles = emptyList(),
                    )
                }
                if (unauthorized) {
                    withContext(Dispatchers.Main.immediate) { onUnauthorized() }
                }
            } catch (t: Throwable) {
                if (gen != generation) return@launch
                update {
                    it.copy(
                        libraryLoading = false,
                        librarySearched = true,
                        libraryError = t.toLibraryMessage(),
                        libraryFolders = emptyList(),
                        libraryFiles = emptyList(),
                    )
                }
            }
        }
    }

    fun dispose() {
        nextGeneration()
        disposed = true
    }
}
