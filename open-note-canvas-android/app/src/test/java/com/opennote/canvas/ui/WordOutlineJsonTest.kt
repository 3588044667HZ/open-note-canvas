package com.opennote.canvas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordOutlineJsonTest {

    @Test
    fun parsesValidOnOutlinePayload() {
        val json = """
            {"items":[
              {"id":"docx-outline-0","level":1,"title":"  Chapter   One  "},
              {"id":"docx-outline-1","level":2,"title":"Section 1.1"},
              {"id":"docx-outline-2","level":"3","title":"Sub"}
            ]}
        """.trimIndent()
        val entries = WordOutlineJson.parse(json)
        assertEquals(3, entries.size)
        assertEquals("docx-outline-0", entries[0].id)
        assertEquals(1, entries[0].level)
        assertEquals("Chapter One", entries[0].title)
        assertNull(entries[0].pageIndex)
        assertEquals(2, entries[1].level)
        assertEquals("Section 1.1", entries[1].title)
        assertEquals(3, entries[2].level)
        assertEquals("Sub", entries[2].title)
    }

    @Test
    fun skipsInvalidEntries() {
        val json = """
            {"items":[
              {"id":"../evil","level":1,"title":"bad id"},
              {"id":"docx-outline-0","level":9,"title":"bad level"},
              {"id":"docx-outline-0","level":0,"title":"bad level"},
              {"id":"docx-outline-0","level":"x","title":"bad level"},
              {"id":"docx-outline-0","level":1,"title":"   "},
              {"id":"docx-outline-0","level":1,"title":123},
              "not-an-object",
              {"id":"docx-outline-0","level":1,"title":"Good"},
              {"id":"docx-outline-0","level":2,"title":"Duplicate id"}
            ]}
        """.trimIndent()
        val entries = WordOutlineJson.parse(json)
        assertEquals(1, entries.size)
        assertEquals("Good", entries[0].title)
        assertEquals(1, entries[0].level)
    }

    @Test
    fun malformedPayloadsReturnEmpty() {
        assertTrue(WordOutlineJson.parse(null).isEmpty())
        assertTrue(WordOutlineJson.parse("").isEmpty())
        assertTrue(WordOutlineJson.parse("   ").isEmpty())
        assertTrue(WordOutlineJson.parse("not json").isEmpty())
        assertTrue(WordOutlineJson.parse("[]").isEmpty())
        assertTrue(WordOutlineJson.parse("{}").isEmpty())
        assertTrue(WordOutlineJson.parse("{\"items\":{}}").isEmpty())
    }

    @Test
    fun capsEntriesAndTruncatesLongTitles() {
        val longTitle = "x".repeat(400)
        val json = buildString {
            append("{\"items\":[")
            for (i in 0 until 520) {
                if (i > 0) append(',')
                append("{\"id\":\"docx-outline-$i\",\"level\":1,\"title\":\"")
                append(if (i == 0) longTitle else "T$i")
                append("\"}")
            }
            append("]}")
        }
        val entries = WordOutlineJson.parse(json)
        assertEquals(WordOutlineJson.MAX_ENTRIES, entries.size)
        assertEquals(WordOutlineJson.MAX_TITLE_LENGTH, entries[0].title.length)
        assertEquals("T499", entries.last().title)
    }

    @Test
    fun validatesSafeDomIds() {
        assertTrue(WordOutlineJson.isSafeId("docx-outline-0"))
        assertTrue(WordOutlineJson.isSafeId("docx-outline-12-1"))
        assertFalse(WordOutlineJson.isSafeId("docx-outline-"))
        assertFalse(WordOutlineJson.isSafeId("docx-outline-a b"))
        assertFalse(WordOutlineJson.isSafeId("other-id"))
        assertFalse(WordOutlineJson.isSafeId("docx-outline-0');alert(1);//"))
        assertFalse(WordOutlineJson.isSafeId("docx-outline-" + "a".repeat(65)))
        assertFalse(WordOutlineJson.isSafeId(null))
    }

    @Test
    fun scrollScriptOnlyForSafeIds() {
        val script = WordOutlineJson.scrollScript("docx-outline-3")
        assertNotNull(script)
        assertTrue(script!!.contains("__docxOutlineScrollTo"))
        assertTrue(script.contains("'docx-outline-3'"))
        assertNull(WordOutlineJson.scrollScript("docx-outline-0');alert(1);//"))
        assertNull(WordOutlineJson.scrollScript("x"))
        assertNull(WordOutlineJson.scrollScript(null))
    }
}
