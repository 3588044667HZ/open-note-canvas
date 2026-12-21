package com.opennote.canvas.library

import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.ObjectKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/** A single hit from the local Canvas note tree (notebook title, page title or object text). */
data class NoteSearchResult(
    val kind: String,
    val notebookId: String,
    val notebookTitle: String = "",
    val sectionId: String? = null,
    val sectionTitle: String = "",
    val pageId: String? = null,
    val pageTitle: String = "",
    val title: String = "",
    val path: String = "",
    val snippet: String = "",
    val matchIn: String = "",
)

/**
 * Pure local search over the Canvas tree: notebook titles, page titles and readable object text
 * (TEXT, STICKY, LIST/CHECKLIST items, TABLE cell text, LINK text). Case-insensitive substring
 * matching, works for CJK. Unknown/malformed payloads are skipped safely.
 */
object UnifiedNoteSearch {
    const val KIND_NOTEBOOK = "notebook"
    const val KIND_PAGE = "page"
    const val MATCH_TITLE = "title"
    const val MATCH_CONTENT = "content"

    const val DEFAULT_LIMIT = 50
    const val SNIPPET_BEFORE = 40
    const val SNIPPET_AFTER = 60

    private val WHITESPACE = Regex("\\s+")

    fun searchNotes(
        notebooks: List<CanvasNotebook>,
        query: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<NoteSearchResult> {
        val q = query.trim()
        if (q.isEmpty() || limit <= 0) return emptyList()
        val needle = q.lowercase(Locale.ROOT)
        val out = ArrayList<NoteSearchResult>()

        // Tier 1: notebook titles + page titles (title matches rank before content matches).
        for (nb in notebooks) {
            if (nb.deleted) continue
            val nbTitle = nb.title.ifBlank { "(untitled notebook)" }
            if (nb.title.contains(needle, ignoreCase = true)) {
                out.add(
                    NoteSearchResult(
                        kind = KIND_NOTEBOOK,
                        notebookId = nb.id,
                        notebookTitle = nbTitle,
                        title = nbTitle,
                        path = "",
                        snippet = "",
                        matchIn = MATCH_TITLE,
                    ),
                )
                if (out.size >= limit) return out
            }
            for (sec in nb.sections) {
                if (sec.deleted) continue
                val secTitle = sec.title.ifBlank { "(untitled section)" }
                val path = pathOf(nbTitle, secTitle)
                for (page in sec.pages) {
                    if (page.deleted) continue
                    if (page.title.contains(needle, ignoreCase = true)) {
                        val pageTitle = page.title.ifBlank { "(untitled page)" }
                        out.add(
                            NoteSearchResult(
                                kind = KIND_PAGE,
                                notebookId = nb.id,
                                notebookTitle = nbTitle,
                                sectionId = sec.id,
                                sectionTitle = secTitle,
                                pageId = page.id,
                                pageTitle = pageTitle,
                                title = pageTitle,
                                path = path,
                                snippet = "",
                                matchIn = MATCH_TITLE,
                            ),
                        )
                        if (out.size >= limit) return out
                    }
                }
            }
        }

        // Tier 2: readable object text on pages.
        for (nb in notebooks) {
            if (nb.deleted) continue
            val nbTitle = nb.title.ifBlank { "(untitled notebook)" }
            for (sec in nb.sections) {
                if (sec.deleted) continue
                val secTitle = sec.title.ifBlank { "(untitled section)" }
                val path = pathOf(nbTitle, secTitle)
                for (page in sec.pages) {
                    if (page.deleted) continue
                    var hit: String? = null
                    for (obj in page.objects) {
                        if (obj.deleted) continue
                        for (text in readableTexts(obj)) {
                            if (text.contains(needle, ignoreCase = true)) {
                                hit = text
                                break
                            }
                        }
                        if (hit != null) break
                    }
                    if (hit != null) {
                        val pageTitle = page.title.ifBlank { "(untitled page)" }
                        out.add(
                            NoteSearchResult(
                                kind = KIND_PAGE,
                                notebookId = nb.id,
                                notebookTitle = nbTitle,
                                sectionId = sec.id,
                                sectionTitle = secTitle,
                                pageId = page.id,
                                pageTitle = pageTitle,
                                title = pageTitle,
                                path = path,
                                snippet = snippetFor(hit, q),
                                matchIn = MATCH_CONTENT,
                            ),
                        )
                        if (out.size >= limit) return out
                    }
                }
            }
        }
        return out
    }

    /** Extracts readable strings from a single object; unsupported kinds yield an empty list. */
    fun readableTexts(obj: CanvasObject): List<String> {
        if (obj.deleted) return emptyList()
        val payload = runCatching {
            CanvasJson.parseToJsonElement(obj.payloadJson) as? JsonObject
        }.getOrNull() ?: return emptyList()
        return when (obj.kind) {
            ObjectKind.TEXT -> buildList {
                payload.stringField("text")?.takeIf { it.isNotBlank() }?.let { add(it) }
                addAll(payload.stringArray("items").filter { it.isNotBlank() })
            }
            ObjectKind.STICKY -> listOfNotNull(payload.stringField("text")?.takeIf { it.isNotBlank() })
            ObjectKind.TABLE -> payload.arrayField("cells")
                ?.mapNotNull { cell ->
                    (cell as? JsonObject)?.stringField("text")?.takeIf { it.isNotBlank() }
                }
                ?: emptyList()
            ObjectKind.LINK -> buildList {
                payload.stringField("text")?.takeIf { it.isNotBlank() }?.let { add(it) }
                payload.stringField("title")?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
            else -> emptyList()
        }
    }

    /** Builds a whitespace-collapsed context window (~[before] + [after] chars) around the match. */
    fun snippetFor(
        text: String,
        query: String,
        before: Int = SNIPPET_BEFORE,
        after: Int = SNIPPET_AFTER,
    ): String {
        val q = query.trim()
        val idx = if (q.isEmpty()) -1 else text.indexOf(q, ignoreCase = true)
        val start: Int
        val end: Int
        if (idx >= 0) {
            start = (idx - before.coerceAtLeast(0)).coerceAtLeast(0)
            end = (idx + q.length + after.coerceAtLeast(0)).coerceAtMost(text.length)
        } else {
            start = 0
            end = text.length.coerceAtMost(before.coerceAtLeast(0) + after.coerceAtLeast(0))
        }
        val raw = if (start < end) text.substring(start, end) else ""
        val collapsed = raw.replace(WHITESPACE, " ").trim()
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < text.length) "…" else ""
        return prefix + collapsed + suffix
    }

    /** First non-deleted page of a notebook as (notebookId, sectionId, pageId), or null when empty. */
    fun firstPageOf(notebooks: List<CanvasNotebook>, notebookId: String): Triple<String, String, String>? {
        val nb = notebooks.firstOrNull { it.id == notebookId && !it.deleted } ?: return null
        for (sec in nb.sections) {
            if (sec.deleted) continue
            val page = sec.pages.firstOrNull { !it.deleted } ?: continue
            return Triple(nb.id, sec.id, page.id)
        }
        return null
    }

    private fun pathOf(notebookTitle: String, sectionTitle: String): String =
        "$notebookTitle / $sectionTitle"

    private fun JsonObject.stringField(key: String): String? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p is JsonNull || !p.isString) return null
        return p.content
    }

    private fun JsonObject.arrayField(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.stringArray(key: String): List<String> {
        val arr = arrayField(key) ?: return emptyList()
        return arr.mapNotNull { el ->
            val p = el as? JsonPrimitive ?: return@mapNotNull null
            if (p is JsonNull || !p.isString) null else p.content
        }
    }
}
