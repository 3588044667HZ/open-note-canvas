package data

import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.ObjectKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

const val NOTE_SEARCH_KIND_NOTEBOOK = "notebook"
const val NOTE_SEARCH_KIND_PAGE = "page"
const val NOTE_SEARCH_MATCH_TITLE = "title"
const val NOTE_SEARCH_MATCH_CONTENT = "content"
const val DEFAULT_NOTE_SEARCH_LIMIT = 50
const val SEARCH_SNIPPET_BEFORE = 40
const val SEARCH_SNIPPET_AFTER = 60

data class NoteSearchResult(
    val kind: String,
    val notebookId: String,
    val sectionId: String? = null,
    val pageId: String? = null,
    val notebookTitle: String = "",
    val sectionTitle: String = "",
    val pageTitle: String = "",
    val title: String = "",
    val path: String = "",
    val snippet: String = "",
    val matchIn: String = NOTE_SEARCH_MATCH_TITLE,
)

fun collapseSearchWhitespace(text: String): String {
    val sb = StringBuilder(text.length)
    var pendingSpace = false
    for (ch in text) {
        if (ch.isWhitespace()) {
            if (sb.isNotEmpty()) pendingSpace = true
        } else {
            if (pendingSpace) {
                sb.append(' ')
                pendingSpace = false
            }
            sb.append(ch)
        }
    }
    return sb.toString()
}

fun snippetForSearchMatch(
    text: String,
    query: String,
    before: Int = SEARCH_SNIPPET_BEFORE,
    after: Int = SEARCH_SNIPPET_AFTER,
): String {
    val collapsed = collapseSearchWhitespace(text)
    if (collapsed.isEmpty()) return ""
    val needle = query.trim().lowercase()
    val index = if (needle.isEmpty()) -1 else collapsed.lowercase().indexOf(needle)
    if (index < 0) {
        val max = (before.coerceAtLeast(0) + after.coerceAtLeast(0)).coerceAtLeast(0)
        return if (collapsed.length <= max) collapsed else collapsed.take(max) + "…"
    }
    val matchEnd = (index + needle.length).coerceAtMost(collapsed.length)
    val start = (index - before.coerceAtLeast(0)).coerceAtLeast(0)
    val end = (matchEnd + after.coerceAtLeast(0)).coerceAtMost(collapsed.length)
    val sb = StringBuilder()
    if (start > 0) sb.append('…')
    sb.append(collapsed, start, end)
    if (end < collapsed.length) sb.append('…')
    return sb.toString()
}

private fun primitiveText(element: JsonElement?): String? {
    val p = element as? JsonPrimitive ?: return null
    if (!p.isString) return null
    return p.content.takeIf { it.isNotBlank() }
}

fun searchableObjectTexts(obj: CanvasObject): List<String> {
    if (obj.deleted) return emptyList()
    val json = obj.payloadJson.trim()
    if (json.isEmpty()) return emptyList()
    val root = runCatching { CanvasJson.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return emptyList()
    return when (obj.kind) {
        ObjectKind.TEXT -> {
            val out = ArrayList<String>()
            val items = root["items"] as? JsonArray
            if (items != null) {
                for (el in items) primitiveText(el)?.let { out.add(it) }
                if (out.isNotEmpty() || root.containsKey("listStyle")) return out
            }
            primitiveText(root["text"])?.let { out.add(it) }
            out
        }
        ObjectKind.STICKY -> listOfNotNull(primitiveText(root["text"]))
        ObjectKind.TABLE -> {
            val cells = root["cells"] as? JsonArray ?: return emptyList()
            cells.mapNotNull { cell -> primitiveText((cell as? JsonObject)?.get("text")) }
        }
        ObjectKind.LINK -> listOfNotNull(
            primitiveText(root["title"]),
            primitiveText(root["label"]),
            primitiveText(root["text"]),
        ).distinct()
        else -> emptyList()
    }
}

private fun pageSearchResult(
    notebookId: String,
    notebookTitle: String,
    sectionId: String,
    sectionTitle: String,
    page: CanvasPage,
    title: String,
    snippet: String,
    matchIn: String,
): NoteSearchResult = NoteSearchResult(
    kind = NOTE_SEARCH_KIND_PAGE,
    notebookId = notebookId,
    sectionId = sectionId,
    pageId = page.id,
    notebookTitle = notebookTitle,
    sectionTitle = sectionTitle,
    pageTitle = title,
    title = title,
    path = "$notebookTitle / $sectionTitle",
    snippet = snippet,
    matchIn = matchIn,
)

private fun firstContentSnippet(page: CanvasPage, needle: String, query: String): String? {
    for (obj in page.objects) {
        if (obj.deleted) continue
        val texts = runCatching { searchableObjectTexts(obj) }.getOrDefault(emptyList())
        for (text in texts) {
            if (text.lowercase().contains(needle)) return snippetForSearchMatch(text, query)
        }
    }
    return null
}

fun searchNotes(
    notebooks: List<CanvasNotebook>,
    query: String,
    limit: Int = DEFAULT_NOTE_SEARCH_LIMIT,
): List<NoteSearchResult> {
    val q = query.trim()
    if (q.isEmpty() || limit <= 0) return emptyList()
    val needle = q.lowercase()
    val results = ArrayList<NoteSearchResult>()

    for (nb in notebooks) {
        if (results.size >= limit) return results
        if (nb.deleted) continue
        val rawTitle = nb.title
        if (rawTitle.lowercase().contains(needle)) {
            results.add(
                NoteSearchResult(
                    kind = NOTE_SEARCH_KIND_NOTEBOOK,
                    notebookId = nb.id,
                    notebookTitle = rawTitle,
                    title = rawTitle.ifBlank { "Untitled notebook" },
                    path = "",
                    snippet = snippetForSearchMatch(rawTitle, q),
                    matchIn = NOTE_SEARCH_MATCH_TITLE,
                ),
            )
        }
    }

    for (nb in notebooks) {
        if (nb.deleted) continue
        val nbTitle = nb.title.ifBlank { "Untitled notebook" }
        for (sec in nb.sections) {
            if (sec.deleted) continue
            val secTitle = sec.title.ifBlank { "Untitled section" }
            for (page in sec.pages) {
                if (page.deleted) continue
                if (results.size >= limit) return results
                val rawTitle = page.title
                if (rawTitle.lowercase().contains(needle)) {
                    results.add(
                        pageSearchResult(
                            notebookId = nb.id,
                            notebookTitle = nbTitle,
                            sectionId = sec.id,
                            sectionTitle = secTitle,
                            page = page,
                            title = rawTitle.ifBlank { "Untitled page" },
                            snippet = snippetForSearchMatch(rawTitle, q),
                            matchIn = NOTE_SEARCH_MATCH_TITLE,
                        ),
                    )
                }
            }
        }
    }

    for (nb in notebooks) {
        if (nb.deleted) continue
        val nbTitle = nb.title.ifBlank { "Untitled notebook" }
        for (sec in nb.sections) {
            if (sec.deleted) continue
            val secTitle = sec.title.ifBlank { "Untitled section" }
            for (page in sec.pages) {
                if (page.deleted) continue
                if (results.size >= limit) return results
                if (page.title.lowercase().contains(needle)) continue
                val snippet = firstContentSnippet(page, needle, q) ?: continue
                results.add(
                    pageSearchResult(
                        notebookId = nb.id,
                        notebookTitle = nbTitle,
                        sectionId = sec.id,
                        sectionTitle = secTitle,
                        page = page,
                        title = page.title.ifBlank { "Untitled page" },
                        snippet = snippet,
                        matchIn = NOTE_SEARCH_MATCH_CONTENT,
                    ),
                )
            }
        }
    }
    return results
}
