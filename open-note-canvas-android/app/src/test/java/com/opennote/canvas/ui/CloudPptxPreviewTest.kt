package com.opennote.canvas.ui

import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.canPreview
import com.opennote.canvas.core.effectivePreviewKind
import com.opennote.canvas.core.isPptx
import com.opennote.canvas.library.pptxPreviewTargetFile
import com.opennote.canvas.library.safePreviewFileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CloudPptxPreviewTest {

    @Test
    fun pptxAssetSpecAllowsHostAndDocument() {
        val html = pptxAssetSpec("index.html")
        assertNotNull(html)
        assertEquals("text/html", html!!.mime)
        assertEquals("utf-8", html.encoding)

        val host = pptxAssetSpec("pptx_host.js")
        assertNotNull(host)
        assertEquals("application/javascript", host!!.mime)
        assertEquals("utf-8", host.encoding)

        val doc = pptxAssetSpec("input/document")
        assertNotNull(doc)
        assertEquals(
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            doc!!.mime,
        )
        assertNull(doc.encoding)
    }

    @Test
    fun pptxAssetSpecAssetsMimeAndEncoding() {
        val js = pptxAssetSpec("assets/index-BFU27dVK.js")!!
        assertEquals("application/javascript", js.mime)
        assertEquals("utf-8", js.encoding)

        val wasm = pptxAssetSpec("assets/harfbuzz-CODTKW78.wasm")!!
        assertEquals("application/wasm", wasm.mime)
        assertNull(wasm.encoding)

        val ttf = pptxAssetSpec("assets/Carlito-Regular-BkJcQkis.ttf")!!
        assertEquals("font/ttf", ttf.mime)
        assertNull(ttf.encoding)

        val otf = pptxAssetSpec("assets/TeXGyreAdventor-Regular-BtFgFrdg.otf")!!
        assertEquals("font/otf", otf.mime)
        assertNull(otf.encoding)

        val json = pptxAssetSpec("assets/sources-BCb5D62j.json")!!
        assertEquals("application/json", json.mime)
        assertEquals("utf-8", json.encoding)

        val css = pptxAssetSpec("assets/style.css")!!
        assertEquals("text/css", css.mime)
        assertEquals("utf-8", css.encoding)
    }

    @Test
    fun pptxAssetSpecAllowsLicensesAndFonts() {
        val lic1 = pptxAssetSpec("licenses/pptx-editor-core-LICENSE.txt")!!
        assertEquals("text/plain", lic1.mime)
        assertEquals("utf-8", lic1.encoding)

        val lic2 = pptxAssetSpec("licenses/pptx-editor-core-THIRD_PARTY_NOTICES.md")!!
        assertEquals("text/markdown", lic2.mime)
        assertEquals("utf-8", lic2.encoding)

        val fontIndex = pptxAssetSpec("fonts/index.json")!!
        assertEquals("application/json", fontIndex.mime)
        assertEquals("utf-8", fontIndex.encoding)

        val font = pptxAssetSpec("fonts/custom.ttf")!!
        assertEquals("font/ttf", font.mime)
        assertNull(font.encoding)
    }

    @Test
    fun pptxAssetSpecRejectsEverythingElse() {
        val rejected = listOf(
            "",
            "other.js",
            "assets/",
            "assets",
            "/assets/index.js",
            "assets/sub/file.js",
            "assets/..",
            "assets/../index.html",
            "assets/.hidden.js",
            "assets/..%2fsecret",
            "licenses/../assets/index.js",
            "licenses/sub/license.txt",
            "licenses/.hidden",
            "fonts/..",
            "input/other",
            "input/document/extra",
            "docx-preview.js",
        )
        for (rel in rejected) {
            assertNull("expected rejection for '$rel'", pptxAssetSpec(rel))
        }
    }

    @Test
    fun parsePptxSectionsAcceptsJsonAndPlainInteger() {
        assertEquals(3, parsePptxSections("{\"ok\":true,\"sections\":3,\"pages\":3}"))
        assertEquals(2, parsePptxSections("2"))
        assertEquals(0, parsePptxSections(null))
        assertEquals(0, parsePptxSections(""))
        assertEquals(0, parsePptxSections("{\"ok\":true}"))
        assertEquals(0, parsePptxSections("not json"))
    }

    @Test
    fun previewTempFileNamingSanitizesId() {
        assertEquals("abc_123_xy", safePreviewFileId("abc/123:xy"))
        val dir = File("cache/library-preview")
        val target = pptxPreviewTargetFile(dir, "folder/file:01", 1700000000000L)
        assertEquals(dir, target.parentFile)
        assertEquals("folder_file_01_1700000000000.pptx", target.name)
    }

    @Test
    fun coreClassifiesPptxPreviewableAndPptDownloadOnly() {
        val pptx = LibraryFile(
            id = "f1",
            name = "deck.pptx",
            ext = "pptx",
            previewKind = "download",
        )
        assertTrue(pptx.isPptx)
        assertEquals("pptx", pptx.effectivePreviewKind)
        assertTrue(pptx.canPreview)

        val ppt = LibraryFile(
            id = "f2",
            name = "old.ppt",
            ext = "ppt",
            previewKind = "download",
        )
        assertFalse(ppt.isPptx)
        assertEquals("download", ppt.effectivePreviewKind)
        assertFalse(ppt.canPreview)

        val docx = LibraryFile(
            id = "f3",
            name = "doc.docx",
            ext = "docx",
            previewKind = "download",
        )
        assertEquals("word", docx.effectivePreviewKind)
        assertTrue(docx.canPreview)
        assertFalse(docx.isPptx)
    }

    @Test
    fun bundledOfficeAssetsMatchWhitelist() {
        val root = File("src/main/assets/office")
        assertTrue("assets/office should exist at ${root.absolutePath}", root.isDirectory)
        assertTrue(File(root, "index.html").isFile)
        assertTrue(File(root, "pptx_host.js").isFile)
        assertNotNull(pptxAssetSpec("index.html"))
        val assets = File(root, "assets")
        val assetFiles = assets.listFiles()?.filter { it.isFile }.orEmpty()
        assertTrue("expected bundled editor/browser/font assets", assetFiles.size > 20)
        assertTrue(assetFiles.any { it.name.startsWith("index-") && it.name.endsWith(".js") })
        assertTrue(assetFiles.any { it.name.startsWith("editor-") && it.name.endsWith(".js") })
        assertTrue(assetFiles.any { it.name.startsWith("browser-") && it.name.endsWith(".js") })
        assertTrue(assetFiles.any { it.name.endsWith(".wasm") })
        for (f in assetFiles) {
            val spec = pptxAssetSpec("assets/${f.name}")
            assertNotNull("asset not whitelisted: ${f.name}", spec)
            if (f.name.endsWith(".wasm") || f.name.endsWith(".ttf") || f.name.endsWith(".otf")) {
                assertNull("binary asset must have null encoding: ${f.name}", spec!!.encoding)
            }
        }
        val licenses = File(root, "licenses").listFiles()?.filter { it.isFile }.orEmpty()
        assertTrue(licenses.any { it.name.contains("pptx-editor-core-LICENSE") })
        assertTrue(licenses.any { it.name.contains("docx-preview-LICENSE") })
        assertTrue(licenses.size >= 10)
        for (f in licenses) {
            assertNotNull("license not whitelisted: ${f.name}", pptxAssetSpec("licenses/${f.name}"))
        }
    }
}
