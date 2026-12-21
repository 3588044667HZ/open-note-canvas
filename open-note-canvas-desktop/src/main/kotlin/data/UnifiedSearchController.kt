package data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.LibrarySearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

const val UNIFIED_SEARCH_LIMIT = 50
const val LIBRARY_SEARCH_LIMIT = 50
const val UNIFIED_SEARCH_DEBOUNCE_MS = 300L

class UnifiedSearchController(
    private val notesTree: () -> List<CanvasNotebook>,
    private val librarySearch: suspend (String, Int) -> LibrarySearchResult,
    private val paired: () -> Boolean = { true },
    private val onUnauthorized: () -> Unit = {},
    private val limit: Int = UNIFIED_SEARCH_LIMIT,
) {
    var query by mutableStateOf("")
    var activeQuery by mutableStateOf("")
        private set
    var notesResults by mutableStateOf<List<NoteSearchResult>>(emptyList())
        private set
    var notesLoading by mutableStateOf(false)
        private set
    var notesError by mutableStateOf<String?>(null)
        private set
    var notesSearched by mutableStateOf(false)
        private set
    var libraryResult by mutableStateOf<LibrarySearchResult?>(null)
        private set
    var libraryLoading by mutableStateOf(false)
        private set
    var libraryError by mutableStateOf<String?>(null)
        private set
    var librarySearched by mutableStateOf(false)
        private set
    var libraryUnauthorized by mutableStateOf(false)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var libraryJob: Job? = null
    private var seq = 0L

    val libraryResultCount: Int
        get() = (libraryResult?.folders?.size ?: 0) + (libraryResult?.files?.size ?: 0)

    val hasAnyResults: Boolean
        get() = notesResults.isNotEmpty() || libraryResultCount > 0

    fun clearResults() {
        seq++
        libraryJob?.cancel()
        libraryJob = null
        activeQuery = ""
        notesResults = emptyList()
        notesLoading = false
        notesError = null
        notesSearched = false
        libraryResult = null
        libraryLoading = false
        libraryError = null
        librarySearched = false
        libraryUnauthorized = false
    }

    fun search(rawQuery: String = query, force: Boolean = false) {
        val q = rawQuery.trim()
        if (q.isEmpty()) {
            clearResults()
            return
        }
        if (!force && q == activeQuery && (libraryLoading || librarySearched || notesSearched)) return
        seq++
        val mySeq = seq
        libraryJob?.cancel()
        libraryJob = null

        activeQuery = q
        notesLoading = true
        notesError = null
        notesSearched = false
        val notesOutcome = runCatching { searchNotes(notesTree(), q, limit) }
        notesResults = notesOutcome.getOrDefault(emptyList())
        notesError = notesOutcome.exceptionOrNull()?.let { "Notes search failed: ${it.message ?: it.javaClass.simpleName}" }
        notesLoading = false
        notesSearched = true

        libraryResult = null
        libraryError = null
        librarySearched = false
        libraryUnauthorized = false
        if (!paired()) {
            libraryLoading = false
            librarySearched = true
            libraryError = "Pair this device to search Cloud Library."
            return
        }
        libraryLoading = true
        libraryJob = scope.launch {
            try {
                val res = librarySearch(q, limit)
                if (mySeq != seq) return@launch
                libraryResult = res
                libraryError = null
                libraryLoading = false
                librarySearched = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (mySeq != seq) return@launch
                val unauthorized = e is ApiException && (e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401)
                if (unauthorized) {
                    libraryUnauthorized = true
                    runCatching { onUnauthorized() }
                }
                libraryResult = null
                libraryError = librarySearchErrorMessage(e)
                libraryLoading = false
                librarySearched = true
            }
        }
    }

    fun close() {
        seq++
        libraryJob?.cancel()
        libraryJob = null
        scope.cancel()
    }
}
