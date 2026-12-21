package com.opennote.canvas.library

import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasObject
import com.opennote.canvas.core.CanvasPage
import com.opennote.canvas.core.CanvasSection
import com.opennote.canvas.core.ObjectKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedNoteSearchTest {

    private var seq = 0

    private fun obj(kind: ObjectKind, payload: String, id: String = "o${++seq}"): CanvasObject =
        CanvasObject(id = id, kind = kind, payloadJson = payload)

    private fun page(id: String, title: String, objects: List<CanvasObject> = emptyList()): CanvasPage =
        CanvasPage(id = id, sectionId = "s-$id", title = title, objects = objects)

    private fun section(id: String, title: String, pages: List<CanvasPage>): CanvasSection =
        CanvasSection(id = id, canvasId = "nb-$id", title = title, pages = pages)

    private fun notebook(id: String, title: String, sections: List<CanvasSection> = emptyList()): CanvasNotebook =
        CanvasNotebook(id = id, title = title, sections = sections)

    private fun singlePageTree(objects: List<CanvasObject>): List<CanvasNotebook> =
        listOf(notebook("nb1", "Notebook", listOf(section("sec1", "Section", listOf(page("p1", "Page One", objects))))))

    @Test
    fun blankQueryOrNonPositiveLimitReturnsEmpty() {
        val tree = singlePageTree(listOf(obj(ObjectKind.TEXT, """{"text":"needle"}""")))
        assertTrue(UnifiedNoteSearch.searchNotes(tree, "").isEmpty())
        assertTrue(UnifiedNoteSearch.searchNotes(tree, "   \n\t ").isEmpty())
        assertTrue(UnifiedNoteSearch.searchNotes(tree, "needle", limit = 0).isEmpty())
        assertTrue(UnifiedNoteSearch.searchNotes(tree, "needle", limit = -3).isEmpty())
    }

    @Test
    fun notebookTitleMatchesCaseInsensitively() {
        val tree = listOf(notebook("nb1", "Physics Notes"))
        val results = UnifiedNoteSearch.searchNotes(tree, "pHYSICS")
        assertEquals(1, results.size)
        val r = results[0]
        assertEquals(UnifiedNoteSearch.KIND_NOTEBOOK, r.kind)
        assertEquals("nb1", r.notebookId)
        assertEquals("Physics Notes", r.title)
        assertEquals("Physics Notes", r.notebookTitle)
        assertEquals("", r.path)
        assertEquals(UnifiedNoteSearch.MATCH_TITLE, r.matchIn)
        assertNull(r.sectionId)
        assertNull(r.pageId)
    }

    @Test
    fun pageTitleMatchReturnsPageResultWithPath() {
        val tree = listOf(
            notebook(
                "nb1",
                "Math",
                listOf(section("sec1", "Algebra", listOf(page("p1", "Quadratic Equations")))),
            ),
        )
        val results = UnifiedNoteSearch.searchNotes(tree, "  quadratic  ")
        assertEquals(1, results.size)
        val r = results[0]
        assertEquals(UnifiedNoteSearch.KIND_PAGE, r.kind)
        assertEquals("nb1", r.notebookId)
        assertEquals("sec1", r.sectionId)
        assertEquals("p1", r.pageId)
        assertEquals("Math", r.notebookTitle)
        assertEquals("Algebra", r.sectionTitle)
        assertEquals("Quadratic Equations", r.title)
        assertEquals("Quadratic Equations", r.pageTitle)
        assertEquals("Math / Algebra", r.path)
        assertEquals(UnifiedNoteSearch.MATCH_TITLE, r.matchIn)
        assertEquals("", r.snippet)
    }

    @Test
    fun textPayloadMatchesContentWithSnippet() {
        val tree = singlePageTree(
            listOf(
                obj(
                    ObjectKind.TEXT,
                    """{"text":"Hello \"World\" needle inside the sentence","color":4279308561,"fontSize":28.0}""",
                ),
            ),
        )
        val results = UnifiedNoteSearch.searchNotes(tree, "NEEDLE")
        assertEquals(1, results.size)
        val r = results[0]
        assertEquals(UnifiedNoteSearch.KIND_PAGE, r.kind)
        assertEquals(UnifiedNoteSearch.MATCH_CONTENT, r.matchIn)
        assertEquals("p1", r.pageId)
        assertEquals("Notebook / Section", r.path)
        assertTrue(r.snippet.contains("needle"))
        assertTrue(r.snippet.contains("Hello \"World\""))
    }

    @Test
    fun stickyPayloadMatchesContent() {
        val tree = singlePageTree(
            listOf(obj(ObjectKind.STICKY, """{"text":"Remember to buy oat milk","color":4294946946,"textColor":4279308561}""")),
        )
        val results = UnifiedNoteSearch.searchNotes(tree, "OAT MILK")
        assertEquals(1, results.size)
        assertEquals(UnifiedNoteSearch.MATCH_CONTENT, results[0].matchIn)
        assertTrue(results[0].snippet.contains("oat milk"))
    }

    @Test
    fun listAndChecklistItemsMatchContent() {
        val tree = singlePageTree(
            listOf(
                obj(
                    ObjectKind.TEXT,
                    """{"listStyle":"bullet","items":["First bullet","Alpha Beta gamma"],"color":"#FF111827"}""",
                    id = "list1",
                ),
                obj(
                    ObjectKind.TEXT,
                    """{"listStyle":"checklist","items":["Pay rent","Ship the release"],"checked":[false,true]}""",
                    id = "check1",
                ),
            ),
        )
        val bullet = UnifiedNoteSearch.searchNotes(tree, "alpha beta")
        assertEquals(1, bullet.size)
        assertEquals(UnifiedNoteSearch.MATCH_CONTENT, bullet[0].matchIn)
        assertTrue(bullet[0].snippet.contains("Alpha Beta"))

        val checklist = UnifiedNoteSearch.searchNotes(tree, "RELEASE")
        assertEquals(1, checklist.size)
        assertTrue(checklist[0].snippet.contains("release"))
    }

    @Test
    fun tableCellTextMatchesContent() {
        val table = """{"rows":2,"cols":2,"cells":[{"r":0,"c":0,"text":"Header"},{"r":1,"c":1,"text":"Revenue 2026 target"}]}"""
        val tree = singlePageTree(listOf(obj(ObjectKind.TABLE, table)))
        val results = UnifiedNoteSearch.searchNotes(tree, "revenue 2026")
        assertEquals(1, results.size)
        assertEquals(UnifiedNoteSearch.MATCH_CONTENT, results[0].matchIn)
        assertTrue(results[0].snippet.contains("Revenue 2026"))
    }

    @Test
    fun unknownMalformedAndUnsupportedPayloadsAreSkippedSafely() {
        val tree = singlePageTree(
            listOf(
                obj(ObjectKind.STROKE, """{"text":"needle","points":[{"x":1,"y":2}]}"""),
                obj(ObjectKind.IMAGE, """{"fit":"needle","caption":"needle"}"""),
                obj(ObjectKind.TEXT, "{not valid json"),
                obj(ObjectKind.STICKY, "[1,2,3]"),
                obj(ObjectKind.TABLE, """{"rows":2,"cells":"needle"}"""),
                obj(ObjectKind.SHAPE, """{"text":"needle"}"""),
                obj(ObjectKind.TEXT, ""),
                obj(ObjectKind.TEXT, "{}"),
            ),
        )
        assertTrue(UnifiedNoteSearch.searchNotes(tree, "needle").isEmpty())
        // ensure readableTexts itself never throws
        for (obj in tree[0].sections[0].pages[0].objects) {
            assertTrue(UnifiedNoteSearch.readableTexts(obj).isEmpty())
        }
    }

    @Test
    fun chineseSubstringAndCaseInsensitiveLatinMatch() {
        val tree = listOf(
            notebook(
                "nb1",
                "会议记录",
                listOf(
                    section(
                        "sec1",
                        "项目",
                        listOf(
                            page(
                                "p1",
                                "周会",
                                listOf(
                                    obj(ObjectKind.TEXT, """{"text":"下周三讨论预算方案，并同步 Café 进度"}"""),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val titleHits = UnifiedNoteSearch.searchNotes(tree, "会议")
        assertEquals(1, titleHits.size)
        assertEquals(UnifiedNoteSearch.KIND_NOTEBOOK, titleHits[0].kind)

        val contentHits = UnifiedNoteSearch.searchNotes(tree, "讨论预算")
        assertEquals(1, contentHits.size)
        assertEquals(UnifiedNoteSearch.MATCH_CONTENT, contentHits[0].matchIn)
        assertTrue(contentHits[0].snippet.contains("讨论预算方案"))

        val latinHits = UnifiedNoteSearch.searchNotes(tree, "café")
        assertEquals(1, latinHits.size)
        assertTrue(latinHits[0].snippet.contains("Café"))
    }

    @Test
    fun jsonEscapedUnicodeAndNewlinesAreDecodedForMatching() {
        val tree = singlePageTree(
            listOf(obj(ObjectKind.TEXT, """{"text":"line one\nCaf\u00e9 needle\tline two"}""")),
        )
        val results = UnifiedNoteSearch.searchNotes(tree, "café needle")
        assertEquals(1, results.size)
        val snippet = results[0].snippet
        assertTrue(snippet.contains("Café needle"))
        assertFalse(snippet.contains("\n"))
        assertFalse(snippet.contains("\t"))
    }

    @Test
    fun pageTitleMatchesRankBeforeContentMatches() {
        val tree = listOf(
            notebook(
                "nb1",
                "Notebook",
                listOf(
                    section(
                        "sec1",
                        "S",
                        listOf(
                            page("p1", "Overview", listOf(obj(ObjectKind.TEXT, """{"text":"a needle in content"}"""))),
                            page("p2", "Needle title"),
                        ),
                    ),
                ),
            ),
        )
        val results = UnifiedNoteSearch.searchNotes(tree, "needle")
        assertEquals(2, results.size)
        assertEquals("p2", results[0].pageId)
        assertEquals(UnifiedNoteSearch.MATCH_TITLE, results[0].matchIn)
        assertEquals("p1", results[1].pageId)
        assertEquals(UnifiedNoteSearch.MATCH_CONTENT, results[1].matchIn)
    }

    @Test
    fun notebookAndPageTitleTierTogetherBeforeContent() {
        val tree = listOf(
            notebook(
                "nb1",
                "Delta Book",
                listOf(
                    section(
                        "sec1",
                        "S",
                        listOf(
                            page("p1", "Page", listOf(obj(ObjectKind.TEXT, """{"text":"delta in body"}"""))),
                            page("p2", "Delta Page"),
                        ),
                    ),
                ),
            ),
        )
        val results = UnifiedNoteSearch.searchNotes(tree, "delta")
        assertEquals(3, results.size)
        assertEquals(UnifiedNoteSearch.KIND_NOTEBOOK, results[0].kind)
        assertEquals("p2", results[1].pageId)
        assertEquals(UnifiedNoteSearch.MATCH_TITLE, results[1].matchIn)
        assertEquals("p1", results[2].pageId)
        assertEquals(UnifiedNoteSearch.MATCH_CONTENT, results[2].matchIn)
    }

    @Test
    fun snippetWindowCollapsesWhitespaceAndAddsEllipses() {
        val text = "a".repeat(100) + "\n\n  needle\t  value  " + "b".repeat(120)
        val snippet = UnifiedNoteSearch.snippetFor(text, "NEEDLE")
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
        assertTrue(snippet.contains("needle value"))
        assertFalse(snippet.contains("\n"))
        assertFalse(snippet.contains("\t"))
        assertFalse(snippet.contains("  "))
        assertTrue(snippet.length <= 120)
    }

    @Test
    fun snippetForShortTextAndMissingMatchFallbacks() {
        assertEquals("Needle here", UnifiedNoteSearch.snippetFor("Needle here", "needle"))
        assertEquals("hello world", UnifiedNoteSearch.snippetFor("hello world", "zzz"))
        assertEquals("", UnifiedNoteSearch.snippetFor("", "needle"))
    }

    @Test
    fun limitCapsResultsAndDefaultLimitIs50() {
        val pages = (1..60).map { i -> page("p$i", "Topic $i") }
        val tree = listOf(notebook("nb1", "Book", listOf(section("sec1", "S", pages))))
        assertEquals(5, UnifiedNoteSearch.searchNotes(tree, "topic", limit = 5).size)
        assertEquals(50, UnifiedNoteSearch.searchNotes(tree, "topic").size)
        assertEquals(UnifiedNoteSearch.DEFAULT_LIMIT, 50)
        assertEquals(60, UnifiedNoteSearch.searchNotes(tree, "topic", limit = 100).size)
    }

    @Test
    fun limitAlsoAppliesAcrossTitleAndContentTiers() {
        val pages = (1..10).map { i ->
            page("p$i", "Note $i", listOf(obj(ObjectKind.TEXT, """{"text":"keyword body $i"}""")))
        }
        val tree = listOf(notebook("nb1", "Book", listOf(section("sec1", "S", pages))))
        val results = UnifiedNoteSearch.searchNotes(tree, "keyword", limit = 3)
        assertEquals(3, results.size)
        assertTrue(results.all { it.matchIn == UnifiedNoteSearch.MATCH_CONTENT })
    }

    @Test
    fun noHitsReturnsEmpty() {
        val tree = singlePageTree(listOf(obj(ObjectKind.TEXT, """{"text":"hello world"}""")))
        assertTrue(UnifiedNoteSearch.searchNotes(tree, "missing-term").isEmpty())
        assertTrue(UnifiedNoteSearch.searchNotes(emptyList(), "anything").isEmpty())
    }

    @Test
    fun deletedObjectsAndPagesAreIgnored() {
        val deleted = obj(ObjectKind.TEXT, """{"text":"needle"}""").copy(deleted = true)
        val tree = listOf(
            notebook(
                "nb1",
                "Book",
                listOf(
                    section(
                        "sec1",
                        "S",
                        listOf(
                            page("p1", "Page", listOf(deleted)),
                            page("p2", "needle page").copy(deleted = true),
                        ),
                    ),
                ),
            ),
        )
        assertTrue(UnifiedNoteSearch.searchNotes(tree, "needle").isEmpty())
    }

    @Test
    fun firstPageOfReturnsFirstNonDeletedPageOrNull() {
        val tree = listOf(
            notebook(
                "nb1",
                "Book",
                listOf(
                    section("secEmpty", "Empty", emptyList()),
                    section(
                        "sec1",
                        "S",
                        listOf(
                            page("p0", "Deleted").copy(deleted = true),
                            page("p1", "First"),
                            page("p2", "Second"),
                        ),
                    ),
                ),
            ),
            notebook("nb2", "Empty Book"),
        )
        assertEquals(Triple("nb1", "sec1", "p1"), UnifiedNoteSearch.firstPageOf(tree, "nb1"))
        assertNull(UnifiedNoteSearch.firstPageOf(tree, "nb2"))
        assertNull(UnifiedNoteSearch.firstPageOf(tree, "missing"))
    }

    @Test
    fun readableTextsExtractsOnlyKnownPayloadFields() {
        val text = obj(ObjectKind.TEXT, """{"text":"Plain","fontSize":28.0}""")
        assertEquals(listOf("Plain"), UnifiedNoteSearch.readableTexts(text))

        val table = obj(
            ObjectKind.TABLE,
            """{"rows":2,"cols":2,"color":"needle-in-style","cells":[{"r":0,"c":0,"text":"A1"},{"r":0,"c":1,"text":""},{"r":1,"c":0,"text":42}]}""",
        )
        assertEquals(listOf("A1"), UnifiedNoteSearch.readableTexts(table))

        val list = obj(ObjectKind.TEXT, """{"listStyle":"numbered","items":["One",1,"Two"]}""")
        assertEquals(listOf("One", "Two"), UnifiedNoteSearch.readableTexts(list))
    }
}
