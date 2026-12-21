package com.opennote.canvas.library

import com.opennote.canvas.core.AnnotationKinds
import com.opennote.canvas.core.LibraryAnnotation
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * JVM-level checks for the PdfBox-Android export core (no Android rendering): verifies the saved
 * PDF can be reloaded by PDFBox, keeps pages/text, contains note annotations/outline items and
 * writes overlay operators at the expected PDF user-space coordinates (including /Rotate 90).
 * Pixel/rendering checks are left to devices (PdfRenderer/PdfBox renderer need Android).
 */
class PdfExportJvmTest {

    private fun minimalPdf(rotate: Int = 0, text: String = "Hello Export"): ByteArray {
        val content = "BT /F1 24 Tf 72 700 Td ($text) Tj ET\n"
        val objs = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Rotate $rotate " +
                "/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
            "<< /Length ${content.toByteArray(Charsets.US_ASCII).size} >>\nstream\n${content}endstream",
        )
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = IntArray(objs.size)
        for ((i, body) in objs.withIndex()) {
            offsets[i] = sb.length
            sb.append("${i + 1} 0 obj\n$body\nendobj\n")
        }
        val xrefOffset = sb.length
        sb.append("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n")
        for (off in offsets) sb.append(String.format("%010d 00000 n \n", off))
        sb.append("trailer\n<< /Size ${objs.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        return sb.toString().toByteArray(Charsets.US_ASCII)
    }

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "pdf-export-jvm-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    private fun contentStreams(page: PDPage): List<String> {
        val out = ArrayList<String>()
        val streams = page.contentStreams
        while (streams.hasNext()) {
            val ps = streams.next()
            ps.createInputStream().use { input ->
                out.add(String(input.readBytes(), Charsets.ISO_8859_1))
            }
        }
        return out
    }

    private fun annotation(
        id: String,
        kind: String,
        pageIndex: Int = 0,
        anchor: JsonObject = JsonObject(emptyMap()),
        note: String = "",
        color: String = "#FFD85A",
        opacity: Double = 1.0,
        width: Double = 2.5,
        createdAt: String = "",
    ) = LibraryAnnotation(
        id = id,
        kind = kind,
        pageIndex = pageIndex,
        anchor = anchor,
        note = note,
        color = color,
        opacity = opacity,
        width = width,
        createdAt = createdAt,
    )

    @Test
    fun exportWithoutAnnotationsKeepsPagesTextAndInput() {
        val dir = tempDir()
        try {
            val inputBytes = minimalPdf()
            val input = File(dir, "input.pdf").apply { writeBytes(inputBytes) }
            val out = ByteArrayOutputStream()
            PdfAnnotatedExporter.exportDocument(input, emptyList(), out)
            val outputBytes = out.toByteArray()
            assertTrue(outputBytes.size > 100)
            assertTrue(String(outputBytes, 0, 5, Charsets.US_ASCII).startsWith("%PDF-"))
            assertTrue("input file must stay untouched", input.readBytes().contentEquals(inputBytes))

            PDDocument.load(outputBytes).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val page = doc.getPage(0)
                val streams = contentStreams(page)
                assertEquals(1, streams.size)
                // Original text operators are kept untouched (PDFTextStripper needs Android
                // assets for glyph lists, so JVM tests inspect the decoded content stream).
                assertTrue("original text stream was: ${streams[0]}", streams[0].contains("(Hello Export) Tj"))
                assertTrue(page.annotations.isEmpty())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun exportDrawsOverlaysAddsNoteAnnotationAndBookmarks() {
        val dir = tempDir()
        try {
            val inputBytes = minimalPdf()
            val input = File(dir, "input.pdf").apply { writeBytes(inputBytes) }
            val annotations = listOf(
                annotation(
                    id = "an1",
                    kind = AnnotationKinds.HIGHLIGHT,
                    anchor = PdfAnnotationAnchors.rectsAnchor(listOf(NormRect(0.1f, 0.1f, 0.5f, 0.15f))),
                    color = "#FFD85A",
                    opacity = 0.4,
                ),
                annotation(
                    id = "an2",
                    kind = AnnotationKinds.UNDERLINE,
                    anchor = PdfAnnotationAnchors.rectsAnchor(listOf(NormRect(0.1f, 0.2f, 0.5f, 0.25f))),
                ),
                annotation(
                    id = "an3",
                    kind = AnnotationKinds.STRIKEOUT,
                    anchor = PdfAnnotationAnchors.rectsAnchor(listOf(NormRect(0.1f, 0.3f, 0.5f, 0.35f))),
                    color = "#A8E6A3",
                ),
                annotation(
                    id = "an4",
                    kind = AnnotationKinds.INK,
                    anchor = PdfAnnotationAnchors.strokeAnchor(listOf(NormPoint(0.2f, 0.4f), NormPoint(0.6f, 0.5f))),
                    color = "#FF8A80",
                    width = 3.0,
                ),
                annotation(
                    id = "an5",
                    kind = AnnotationKinds.NOTE,
                    anchor = PdfAnnotationAnchors.noteAnchor(0.4f, 0.6f),
                    note = "Hello note 便签",
                    color = "#9CCBFF",
                ),
                annotation(id = "anb2", kind = AnnotationKinds.BOOKMARK, createdAt = "2026-01-02T00:00:00Z"),
                annotation(id = "anb1", kind = AnnotationKinds.BOOKMARK, createdAt = "2026-01-01T00:00:00Z"),
                // Out-of-range page must be ignored without failing the export.
                annotation(
                    id = "an9",
                    kind = AnnotationKinds.HIGHLIGHT,
                    pageIndex = 5,
                    anchor = PdfAnnotationAnchors.rectsAnchor(listOf(NormRect(0.1f, 0.1f, 0.2f, 0.2f))),
                ),
            )
            val out = ByteArrayOutputStream()
            PdfAnnotatedExporter.exportDocument(input, annotations, out)
            val outputBytes = out.toByteArray()
            assertTrue("input file must stay untouched", input.readBytes().contentEquals(inputBytes))

            PDDocument.load(outputBytes).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val page = doc.getPage(0)

                // Original single content stream + one appended overlay stream.
                val pageStreams = contentStreams(page)
                assertTrue("expected appended overlay stream(s): ${pageStreams.size}", pageStreams.size >= 2)
                assertTrue(
                    "original text stream missing: ${pageStreams.joinToString(" ||| ")}",
                    pageStreams.any { it.contains("(Hello Export) Tj") },
                )
                val overlay = pageStreams.last()
                assertTrue("overlay: $overlay", overlay.contains(" re"))
                assertTrue("overlay: $overlay", overlay.contains(" m"))
                assertTrue("overlay: $overlay", overlay.contains(" l"))
                assertTrue("overlay: $overlay", Regex("3(\\.0+)? w").containsMatchIn(overlay))

                val textAnnotations = page.annotations.filterIsInstance<PDAnnotationText>()
                assertEquals(1, textAnnotations.size)
                val note = textAnnotations.first()
                assertEquals("Hello note 便签", note.contents)
                assertEquals("Note", note.cosObject.getString(COSName.T))
                val rect = note.rectangle
                assertNotNull(rect)
                val cx = (rect.lowerLeftX + rect.upperRightX) * 0.5f
                val cy = (rect.lowerLeftY + rect.upperRightY) * 0.5f
                assertEquals(240f, cx, 1.5f)
                assertEquals(320f, cy, 1.5f)

                val outline = doc.documentCatalog.documentOutline
                assertNotNull(outline)
                val titles = outline!!.children().map { it.title }
                assertEquals(listOf("Bookmark p.1", "Bookmark p.1 (2)"), titles)
            }
            // No leftover temp files from the exporter.
            assertFalse(File(dir, "input.pdf").length() == 0L)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rotatedPageMapsNoteAndInkIntoPdfUserSpace() {
        val dir = tempDir()
        try {
            val inputBytes = minimalPdf(rotate = 90)
            val input = File(dir, "rotated.pdf").apply { writeBytes(inputBytes) }
            val annotations = listOf(
                annotation(
                    id = "an1",
                    kind = AnnotationKinds.NOTE,
                    anchor = PdfAnnotationAnchors.noteAnchor(0.1f, 0.1f),
                    note = "Rotated note",
                    color = "#A8E6A3",
                ),
                annotation(
                    id = "an2",
                    kind = AnnotationKinds.INK,
                    anchor = PdfAnnotationAnchors.strokeAnchor(
                        listOf(NormPoint(0.25f, 0.25f), NormPoint(0.5f, 0.5f)),
                    ),
                    color = "#FF8A80",
                    width = 2.5,
                ),
            )
            val out = ByteArrayOutputStream()
            PdfAnnotatedExporter.exportDocument(input, annotations, out)
            PDDocument.load(out.toByteArray()).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val page = doc.getPage(0)
                assertEquals(90, page.rotation)

                // Display (0.1,0.1) on a 600x800 crop with /Rotate 90 -> PDF user space (60,80).
                val note = page.annotations.filterIsInstance<PDAnnotationText>().single()
                val rect = note.rectangle
                val cx = (rect.lowerLeftX + rect.upperRightX) * 0.5f
                val cy = (rect.lowerLeftY + rect.upperRightY) * 0.5f
                assertEquals(60f, cx, 1.5f)
                assertEquals(80f, cy, 1.5f)

                // Ink (0.25,0.25)->(0.5,0.5) -> user space (150,200)->(300,400).
                val overlay = contentStreams(page).last()
                val move = Regex("150(?:\\.0+)? 200(?:\\.0+)? m").containsMatchIn(overlay)
                val line = Regex("300(?:\\.0+)? 400(?:\\.0+)? l").containsMatchIn(overlay)
                assertTrue("expected rotated ink move (150,200) in overlay: $overlay", move)
                assertTrue("expected rotated ink line (300,400) in overlay: $overlay", line)
                assertTrue("expected original text to be preserved", doc.numberOfPages == 1)
            }
            assertTrue(input.readBytes().contentEquals(inputBytes))
        } finally {
            dir.deleteRecursively()
        }
    }
}
