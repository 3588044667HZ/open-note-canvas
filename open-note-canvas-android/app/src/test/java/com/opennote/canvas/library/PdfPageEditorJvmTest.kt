package com.opennote.canvas.library

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * JVM-level checks for [PdfPageEditor] using PdfBox-Android only: synthetic 5-page PDFs are
 * edited (delete / reorder / rotate / reset / invalid plan) and reloaded to verify output page
 * order (distinct MediaBox widths), /Rotate values, preserved content streams, untouched input
 * and temp-dir cleanup.
 */
class PdfPageEditorJvmTest {

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "pdf-edit-jvm-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    private fun pageWidthFor(originalIndex: Int): Float = 200f + originalIndex * 10f

    private fun pageHeightFor(originalIndex: Int): Float = 300f + originalIndex * 10f

    private fun writePdf(file: File, rotations: List<Int>) {
        PDDocument().use { doc ->
            rotations.forEachIndexed { i, rot ->
                val page = PDPage(PDRectangle(0f, 0f, pageWidthFor(i), pageHeightFor(i)))
                page.rotation = rot
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.addRect(10f + i, 10f, 20f + i, 20f)
                    cs.fill()
                }
            }
            doc.save(file)
        }
    }

    private fun originalIndexOf(page: PDPage): Int {
        val width = page.mediaBox.width
        assertTrue("unexpected page width $width", width >= 199f && width <= 260f)
        return ((width - 200f) / 10f + 0.5f).toInt()
    }

    private fun assertOutputPages(
        output: File,
        expectedOrder: List<Int>,
        expectedRotations: List<Int>,
    ) {
        PDDocument.load(output).use { doc ->
            assertEquals(expectedOrder.size, doc.numberOfPages)
            for (i in expectedOrder.indices) {
                val page = doc.getPage(i)
                val origin = originalIndexOf(page)
                assertEquals("page $i comes from original $origin", expectedOrder[i], origin)
                assertEquals(pageWidthFor(expectedOrder[i]), page.mediaBox.width, 0.1f)
                assertEquals(pageHeightFor(expectedOrder[i]), page.mediaBox.height, 0.1f)
                assertEquals("rotation at output page $i", expectedRotations[i], page.rotation)
                val streams = page.contentStreams
                assertTrue("content stream missing at page $i", streams.hasNext())
                var total = 0
                while (streams.hasNext()) {
                    streams.next().createInputStream().use { input ->
                        total += input.readBytes().size
                    }
                }
                assertTrue("content stream empty at page $i", total > 0)
            }
        }
    }

    @Test
    fun deleteSecondPagePreservesOrderRotationsContentAndInput() {
        val dir = tempDir()
        try {
            val rotations = listOf(0, 90, 0, 180, 0)
            val input = File(dir, "input.pdf")
            writePdf(input, rotations)
            val inputBytes = input.readBytes()
            val output = File(dir, "out.pdf")
            val tempBase = File(dir, "tmp")

            val plan = PdfEditPlan(5).delete(1)
            PdfPageEditor.apply(input, plan, output, tempBase)

            assertOutputPages(output, listOf(0, 2, 3, 4), listOf(0, 0, 180, 0))
            assertTrue("input file must stay untouched", input.readBytes().contentEquals(inputBytes))
            assertFalse(output.length() <= 0L)
            assertTrue(tempBase.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun moveUpAndMoveDownReorderOutputPages() {
        val dir = tempDir()
        try {
            val input = File(dir, "input.pdf")
            writePdf(input, listOf(0, 0, 0, 0, 0))
            val output = File(dir, "out.pdf")
            val tempBase = File(dir, "tmp")

            val plan = PdfEditPlan(5)
                .moveUp(0)       // no-op boundary
                .moveDown(4)     // no-op boundary
                .moveDown(0)     // [1, 0, 2, 3, 4]
                .moveUp(4)       // [1, 0, 2, 4, 3]
            assertEquals(listOf(1, 0, 2, 4, 3), plan.pages.map { it.originalIndex })
            PdfPageEditor.apply(input, plan, output, tempBase)

            assertOutputPages(output, listOf(1, 0, 2, 4, 3), listOf(0, 0, 0, 0, 0))
            assertTrue(tempBase.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rotationDeltaIsAddedToExistingPageRotation() {
        val dir = tempDir()
        try {
            val input = File(dir, "input.pdf")
            writePdf(input, listOf(0, 90, 180, 270, 0))
            val output = File(dir, "out.pdf")
            val tempBase = File(dir, "tmp")

            val plan = PdfEditPlan(5)
                .rotateRight(0)
                .rotateRight(0)   // 0 -> 180
                .rotateRight(1)   // 90 -> 180
                .rotateLeft(2)    // 180 -> 90
                .rotateRight(3)   // 270 -> 0
                .rotateLeft(4)    // 0 -> 270
            PdfPageEditor.apply(input, plan, output, tempBase)

            assertOutputPages(output, listOf(0, 1, 2, 3, 4), listOf(180, 180, 90, 0, 270))
            assertTrue(tempBase.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun singlePageCannotBeDeletedAndStillWritesOnePage() {
        val dir = tempDir()
        try {
            val input = File(dir, "single.pdf")
            writePdf(input, listOf(90))
            val inputBytes = input.readBytes()
            val output = File(dir, "out.pdf")
            val plan = PdfEditPlan(1).delete(0).rotateRight(0)
            assertEquals(1, plan.remainingPages)
            assertEquals(90, plan.pages[0].rotationDelta)

            PdfPageEditor.apply(input, plan, output, File(dir, "tmp"))
            assertOutputPages(output, listOf(0), listOf(180))
            assertTrue(input.readBytes().contentEquals(inputBytes))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resetPlanOutputsOriginalPagesInOriginalOrder() {
        val dir = tempDir()
        try {
            val input = File(dir, "input.pdf")
            val rotations = listOf(0, 90, 180, 270, 0)
            writePdf(input, rotations)
            val output = File(dir, "out.pdf")
            val tempBase = File(dir, "tmp")

            val plan = PdfEditPlan(5)
                .delete(0)
                .moveDown(0)
                .rotateRight(1)
                .reset()
            assertFalse(plan.isModified)

            PdfPageEditor.apply(input, plan, output, tempBase)
            assertOutputPages(output, listOf(0, 1, 2, 3, 4), rotations)
            assertTrue(tempBase.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun outputStreamOverloadWritesValidPdfWithoutTouchingInput() {
        val dir = tempDir()
        try {
            val input = File(dir, "input.pdf")
            writePdf(input, listOf(0, 0, 0, 0, 0))
            val inputBytes = input.readBytes()
            val tempBase = File(dir, "tmp")
            val out = ByteArrayOutputStream()

            PdfPageEditor.apply(input, PdfEditPlan(5).delete(0).rotateLeft(3), out, tempBase)
            val bytes = out.toByteArray()
            assertTrue(bytes.size > 100)
            val reloaded = File(dir, "reloaded.pdf").apply { writeBytes(bytes) }
            // delete(0) leaves [1,2,3,4]; index 3 is original page 4, rotated left by 90 -> 270.
            assertOutputPages(reloaded, listOf(1, 2, 3, 4), listOf(0, 0, 0, 270))
            assertTrue(input.readBytes().contentEquals(inputBytes))
            assertTrue(tempBase.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun emptyPlanIsRejectedAndTempDirIsCleaned() {
        val dir = tempDir()
        try {
            val input = File(dir, "input.pdf")
            writePdf(input, listOf(0, 0, 0, 0, 0))
            val inputBytes = input.readBytes()
            val output = File(dir, "out.pdf")
            val tempBase = File(dir, "tmp")

            val empty = PdfEditPlan(5, emptyList())
            assertThrows(IOException::class.java) {
                PdfPageEditor.apply(input, empty, output, tempBase)
            }
            assertFalse("failed output file must not remain", output.exists())
            assertTrue(input.readBytes().contentEquals(inputBytes))
            assertTrue(tempBase.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun writeRawTextPdf(file: File, rotations: List<Int>) {
        val n = rotations.size
        val objs = ArrayList<String>()
        val pageObjStart = 3
        val fontObj = pageObjStart + n
        val contentObjStart = fontObj + 1
        val kids = (0 until n).joinToString(" ") { "${pageObjStart + it} 0 R" }
        objs += "<< /Type /Catalog /Pages 2 0 R >>"
        objs += "<< /Type /Pages /Kids [$kids] /Count $n >>"
        for (i in 0 until n) {
            objs += "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${pageWidthFor(i)} ${pageHeightFor(i)}] " +
                "/Rotate ${rotations[i]} /Resources << /Font << /F1 $fontObj 0 R >> >> " +
                "/Contents ${contentObjStart + i} 0 R >>"
        }
        objs += "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
        for (i in 0 until n) {
            val content = "BT /F1 12 Tf 20 20 Td (PAGE $i) Tj ET\n"
            val len = content.toByteArray(Charsets.US_ASCII).size
            objs += "<< /Length $len >>\nstream\n${content}endstream"
        }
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
        file.writeBytes(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    @Test
    fun rawTextPdfKeepsTextContentAndFontResourcesAfterReorderAndRotation() {
        val dir = tempDir()
        try {
            val rotations = listOf(0, 90, 0, 180, 0)
            val input = File(dir, "raw.pdf")
            writeRawTextPdf(input, rotations)
            val inputBytes = input.readBytes()
            val output = File(dir, "out.pdf")
            val tempBase = File(dir, "tmp")

            val plan = PdfEditPlan(5)
                .delete(1)       // [0, 2, 3, 4]
                .moveUp(2)       // [0, 3, 2, 4]
                .rotateRight(1)  // original 3: 180 + 90 = 270
            PdfPageEditor.apply(input, plan, output, tempBase)

            val expectedOrder = listOf(0, 3, 2, 4)
            val expectedRotations = listOf(0, 270, 0, 0)
            PDDocument.load(output).use { doc ->
                assertEquals(expectedOrder.size, doc.numberOfPages)
                for (i in expectedOrder.indices) {
                    val page = doc.getPage(i)
                    assertEquals("page $i order", expectedOrder[i], originalIndexOf(page))
                    assertEquals("page $i rotation", expectedRotations[i], page.rotation)
                    val text = StringBuilder()
                    val streams = page.contentStreams
                    while (streams.hasNext()) {
                        streams.next().createInputStream().use { input0 ->
                            text.append(String(input0.readBytes(), Charsets.ISO_8859_1))
                        }
                    }
                    assertTrue(
                        "page $i should keep text PAGE ${expectedOrder[i]} but was $text",
                        text.contains("(PAGE ${expectedOrder[i]}) Tj"),
                    )
                    val resources = page.resources
                    assertTrue("page $i resources missing", resources != null)
                    assertTrue(
                        "page $i font F1 missing after import",
                        resources.fontNames.any { it.name == "F1" },
                    )
                    // Inspect the raw COS font dictionary (PDFontFactory needs Android assets).
                    val fonts = resources.cosObject
                        .getCOSDictionary(com.tom_roush.pdfbox.cos.COSName.FONT)
                    assertTrue("page $i font dict missing", fonts != null)
                    val f1 = fonts.getCOSDictionary(
                        com.tom_roush.pdfbox.cos.COSName.getPDFName("F1"),
                    )
                    assertTrue("page $i F1 entry missing", f1 != null)
                    val baseFont = f1.getDictionaryObject(
                        com.tom_roush.pdfbox.cos.COSName.getPDFName("BaseFont"),
                    ) as? com.tom_roush.pdfbox.cos.COSName
                    assertEquals("page $i F1 should be Helvetica", "Helvetica", baseFont?.name)
                }
            }
            assertTrue("input file must stay untouched", input.readBytes().contentEquals(inputBytes))
            assertTrue(tempBase.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun writeNestedInheritedPdf(file: File) {
        val content0 = "BT /F1 12 Tf 20 20 Td (PAGE 0) Tj ET\n"
        val content1 = "BT /F1 12 Tf 20 20 Td (PAGE 1) Tj ET\n"
        val content2 = "BT /F1 12 Tf 20 20 Td (PAGE 2) Tj ET\n"
        fun stream(s: String): String {
            val len = s.toByteArray(Charsets.US_ASCII).size
            return "<< /Length $len >>\nstream\n${s}endstream"
        }
        val objs = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 3 >>",
            "<< /Type /Pages /Parent 2 0 R /Kids [5 0 R 6 0 R] /Count 2 " +
                "/Resources << /Font << /F1 7 0 R >> >> /Rotate 90 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 220 320] /Rotate 0 " +
                "/Resources << /Font << /F1 7 0 R >> >> /Contents 8 0 R >>",
            // Pages 5 and 6 inherit /Resources and /Rotate 90 from intermediate node 3.
            "<< /Type /Page /Parent 3 0 R /MediaBox [0 0 200 300] /Contents 9 0 R >>",
            "<< /Type /Page /Parent 3 0 R /MediaBox [0 0 210 310] /Contents 10 0 R >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
            stream(content2),
            stream(content0),
            stream(content1),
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
        file.writeBytes(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    @Test
    fun nestedPageTreeWithInheritedAttributesSurvivesReorderAndRotation() {
        val dir = tempDir()
        try {
            val input = File(dir, "nested.pdf")
            writeNestedInheritedPdf(input)
            val inputBytes = input.readBytes()
            val output = File(dir, "out.pdf")
            val tempBase = File(dir, "tmp")

            // Initial order [0,1,2] (pages 5,6,4); rotate original 1 by 90, then move it first.
            val plan = PdfEditPlan(3)
                .rotateRight(1)
                .moveDown(0)
            assertEquals(listOf(1, 0, 2), plan.pages.map { it.originalIndex })
            PdfPageEditor.apply(input, plan, output, tempBase)

            val expectedOrder = listOf(1, 0, 2)
            val expectedRotations = listOf(180, 90, 0)
            PDDocument.load(output).use { doc ->
                assertEquals(3, doc.numberOfPages)
                for (i in expectedOrder.indices) {
                    val page = doc.getPage(i)
                    assertEquals("page $i order", expectedOrder[i], originalIndexOf(page))
                    assertEquals("page $i rotation", expectedRotations[i], page.rotation)
                    val text = StringBuilder()
                    val streams = page.contentStreams
                    while (streams.hasNext()) {
                        streams.next().createInputStream().use { input0 ->
                            text.append(String(input0.readBytes(), Charsets.ISO_8859_1))
                        }
                    }
                    assertTrue(
                        "page $i text should be PAGE ${expectedOrder[i]} but was $text",
                        text.contains("(PAGE ${expectedOrder[i]}) Tj"),
                    )
                    val resources = page.resources
                    assertTrue("page $i inherited resources must survive", resources != null)
                    assertTrue(
                        "page $i inherited font F1 missing",
                        resources.fontNames.any { it.name == "F1" },
                    )
                }
            }
            assertTrue("input file must stay untouched", input.readBytes().contentEquals(inputBytes))
            assertTrue(tempBase.listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mismatchedPlanPageCountIsRejectedAndTempDirIsCleaned() {
        val dir = tempDir()
        try {
            val input = File(dir, "input.pdf")
            writePdf(input, listOf(0, 0, 0, 0, 0))
            val inputBytes = input.readBytes()
            val output = File(dir, "out.pdf")
            val tempBase = File(dir, "tmp")

            assertThrows(IOException::class.java) {
                PdfPageEditor.apply(input, PdfEditPlan(3), output, tempBase)
            }
            assertFalse(output.exists())
            assertTrue(input.readBytes().contentEquals(inputBytes))
            assertTrue(tempBase.listFiles().isNullOrEmpty())

            val missing = File(dir, "missing.pdf")
            assertThrows(IOException::class.java) {
                PdfPageEditor.apply(missing, PdfEditPlan(5), output, tempBase)
            }
            assertFalse(output.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
