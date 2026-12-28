package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.FileOutputStream
import java.io.StringReader
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory

class DocxMathOutcomeTest {

    private val mNs = "http://schemas.openxmlformats.org/officeDocument/2006/math"
    private val wNs = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    private fun run(text: String): String = "<m:r><m:t>$text</m:t></m:r>"

    private fun parseXml(xml: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
    }

    private fun zipFiles(dir: File, name: String, entries: Map<String, ByteArray>): File {
        val file = File(dir, name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((entryName, data) in entries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return file
    }

    private fun docxWithDocumentXml(dir: File, name: String, docXml: String): File =
        zipFiles(
            dir,
            name,
            linkedMapOf(
                "[Content_Types].xml" to
                    ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types " +
                        "xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                        "<Default Extension=\"xml\" ContentType=\"application/xml\"/></Types>")
                        .toByteArray(Charsets.UTF_8),
                "word/document.xml" to docXml.toByteArray(Charsets.UTF_8),
                "word/styles.xml" to
                    ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:styles xmlns:w=\"$wNs\"/>")
                        .toByteArray(Charsets.UTF_8),
            ),
        )

    private fun readDocumentXml(file: File): String {
        ZipFile(file).use { zip ->
            return zip.getInputStream(zip.getEntry("word/document.xml")).use {
                it.readBytes().toString(Charsets.UTF_8)
            }
        }
    }

    private fun <T> withTempDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("docxmath-outcome-test").toFile()
        return try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun outcomeReportsStageAndExceptionDetailsForEveryFailurePath() = withTempDir { dir ->
        val missing = DocxMath.preprocessDocxOutcome(File(dir, "missing.docx"), File(dir, "missing_out.docx"))
        assertEquals(DocxMathResult.FAILED, missing.result)
        assertEquals("input", missing.stage)
        assertNotNull(missing.error)
        assertFalse(File(dir, "missing_out.docx").exists())

        val badZip = File(dir, "bad.docx").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val badOutcome = DocxMath.preprocessDocxOutcome(badZip, File(dir, "bad_out.docx"))
        assertEquals(DocxMathResult.FAILED, badOutcome.result)
        assertEquals("zip-open", badOutcome.stage)
        assertNotNull(badOutcome.error)
        assertTrue(badOutcome.error!!.contains("ZipException"))
        assertFalse(File(dir, "bad_out.docx").exists())

        val noDocument = zipFiles(
            dir,
            "no_doc.docx",
            linkedMapOf("word/styles.xml" to "<w:styles xmlns:w=\"$wNs\"/>".toByteArray(Charsets.UTF_8)),
        )
        val noDocOutcome = DocxMath.preprocessDocxOutcome(noDocument, File(dir, "no_doc_out.docx"))
        assertEquals(DocxMathResult.FAILED, noDocOutcome.result)
        assertEquals("document-entry", noDocOutcome.stage)
        assertNotNull(noDocOutcome.error)

        val plainXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"$wNs\"><w:body>" +
                "<w:p><w:r><w:t>plain text mentioning oMath</w:t></w:r></w:p></w:body></w:document>"
        val plain = docxWithDocumentXml(dir, "plain.docx", plainXml)
        val plainOutcome = DocxMath.preprocessDocxOutcome(plain, File(dir, "plain_out.docx"))
        assertEquals(DocxMathResult.NO_MATH, plainOutcome.result)
        assertEquals("no-math", plainOutcome.stage)
        assertNull(plainOutcome.error)

        val malformedXml =
            "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body>" +
                "<m:oMath><m:r><m:t>x</m:t></m:r></m:oMath><w:r><w:t>unclosed"
        val malformed = docxWithDocumentXml(dir, "malformed.docx", malformedXml)
        val malformedOut = File(dir, "malformed_out.docx")
        val malformedOutcome = DocxMath.preprocessDocxOutcome(malformed, malformedOut)
        assertEquals(DocxMathResult.FAILED, malformedOutcome.result)
        assertEquals("transform", malformedOutcome.stage)
        val error = malformedOutcome.error
        assertNotNull(error)
        assertTrue(error!!.contains("namespaceAware=true"))
        assertTrue(error.contains("namespaceAware=false"))
        assertTrue(error.contains("Exception"))
        assertNotNull(malformedOutcome.cause)
        assertFalse(malformedOut.exists())
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test
    fun deepNestedFormulaFallsBackToMTTextWithoutFailingDocument() = withTempDir { dir ->
        val depth = 8000
        val deep = StringBuilder()
        repeat(depth) { deep.append("<m:box><m:boxPr/>") }
        deep.append(run("DEEP_TEXT"))
        repeat(depth) { deep.append("</m:box>") }
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body><w:p>" +
                "<w:r><w:t>before</w:t></w:r>" +
                "<m:oMath>$deep</m:oMath>" +
                "<w:r><w:t> middle </w:t></w:r>" +
                "<m:oMath>${run("KEEP_ME")}</m:oMath>" +
                "<w:r><w:t> after</w:t></w:r>" +
                "</w:p></w:body></w:document>"
        val input = docxWithDocumentXml(dir, "deep.docx", docXml)
        val output = File(dir, "deep_out.docx")
        val outcome = DocxMath.preprocessDocxOutcome(input, output)
        println("deep outcome result=${outcome.result} fallback=${outcome.fallbackFormulas} err=${outcome.fallbackError}")
        assertEquals(DocxMathResult.CONVERTED, outcome.result)
        assertTrue(output.isFile && output.length() > 0L)
        if (outcome.fallbackFormulas > 0) {
            assertNotNull(outcome.fallbackError)
        }

        val outXml = readDocumentXml(output)
        assertFalse(outXml.contains("oMath"))
        assertTrue(outXml.contains("before"))
        assertTrue(outXml.contains("DEEP_TEXT"))
        assertTrue(outXml.contains("KEEP_ME"))
        assertTrue(outXml.contains("after"))

        val doc = parseXml(outXml)
        val p = doc.getElementsByTagNameNS(wNs, "p").item(0) as Element
        assertEquals("beforeDEEP_TEXT middle KEEP_ME after", p.textContent)
    }

    @Test
    fun namespaceAwareFailureRetriesWithNonNamespaceAwareParser() = withTempDir { dir ->
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body>" +
                "<w:p><w:pPr><w:pStyle w:val=\"A&amp;B&quot;C\"/></w:pPr>" +
                "<w:r><w:t xml:space=\"preserve\">前 </w:t></w:r>" +
                "<m:oMath><m:r><m:t>X⊕Y</m:t></m:r></m:oMath>" +
                "<w:r><w:t xml:space=\"preserve\"> 中 </w:t></w:r>" +
                "<m:oMath><m:f><m:num>${run("p")}</m:num><m:den>${run("q")}</m:den></m:f></m:oMath>" +
                "<w:r><w:t xml:space=\"preserve\"> 后</w:t></w:r></w:p>" +
                "<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"dxa\"/></w:tblPr>" +
                "<w:tr><w:tc><w:tcPr><w:tcW w:w=\"2500\" w:type=\"dxa\"/></w:tcPr><w:p>" +
                "<m:oMathPara><m:oMath>${run("x")}</m:oMath><m:oMath>${run("=1")}</m:oMath></m:oMathPara>" +
                "</w:p></w:tc></w:tr></w:tbl></w:body></w:document>"
        val input = docxWithDocumentXml(dir, "fallback.docx", docXml)
        val output = File(dir, "fallback_out.docx")

        var failedNsAware = false
        var nonNsAttempts = 0
        DocxMath.testParserHook = { namespaceAware, _, _ ->
            if (namespaceAware) {
                failedNsAware = true
                throw IllegalStateException("forced namespace-aware failure")
            }
            nonNsAttempts++
        }
        val outcome = try {
            DocxMath.preprocessDocxOutcome(input, output)
        } finally {
            DocxMath.testParserHook = null
        }
        assertTrue("namespace-aware attempt must have been tried first", failedNsAware)
        assertEquals(1, nonNsAttempts)
        assertEquals(DocxMathResult.CONVERTED, outcome.result)
        assertEquals("done", outcome.stage)
        assertNull(outcome.error)

        val outXml = readDocumentXml(output)
        assertFalse(outXml.contains("oMath"))
        assertFalse(outXml.contains("oMathPara"))
        assertEquals(1, Regex("xmlns:w=").findAll(outXml).count())
        assertEquals(1, Regex("xmlns:m=").findAll(outXml).count())
        assertTrue(outXml.contains("xml:space=\"preserve\""))
        assertTrue(outXml.contains("A&amp;B&quot;C"))

        val doc = parseXml(outXml)
        assertEquals(0, doc.getElementsByTagNameNS(mNs, "oMath").length)
        assertEquals(0, doc.getElementsByTagNameNS(mNs, "oMathPara").length)
        val paragraphs = doc.getElementsByTagNameNS(wNs, "p")
        assertEquals(2, paragraphs.length)
        assertEquals("前 X⊕Y 中 p/q 后", paragraphs.item(0).textContent)
        assertEquals("x=1", paragraphs.item(1).textContent)
        val style = doc.getElementsByTagNameNS(wNs, "pStyle").item(0) as Element
        assertEquals("A&B\"C", style.getAttributeNS(wNs, "val"))
        val tblW = doc.getElementsByTagNameNS(wNs, "tblW").item(0) as Element
        assertEquals("5000", tblW.getAttributeNS(wNs, "w"))
        assertEquals("dxa", tblW.getAttributeNS(wNs, "type"))
        val tcW = doc.getElementsByTagNameNS(wNs, "tcW").item(0) as Element
        assertEquals("2500", tcW.getAttributeNS(wNs, "w"))
    }

    @Test
    fun bothParserAttemptsFailPreserveBothErrors() = withTempDir { dir ->
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\">" +
                "<w:body><w:p><m:oMath>${run("x")}</m:oMath></w:p></w:body></w:document>"
        val input = docxWithDocumentXml(dir, "both_fail.docx", docXml)
        val output = File(dir, "both_fail_out.docx")
        DocxMath.testParserHook = { _, _, _ ->
            throw IllegalStateException("forced parser failure")
        }
        val outcome = try {
            DocxMath.preprocessDocxOutcome(input, output)
        } finally {
            DocxMath.testParserHook = null
        }
        assertEquals(DocxMathResult.FAILED, outcome.result)
        assertEquals("transform", outcome.stage)
        val error = outcome.error!!
        assertTrue(error.contains("namespaceAware=true"))
        assertTrue(error.contains("namespaceAware=false"))
        assertTrue(error.contains("IllegalStateException"))
        assertTrue(error.contains("forced parser failure"))
        assertFalse(output.exists())
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test
    fun doesNotConfigureFeaturesOnFactoryThatDefersValidationLikeAndroid() = withTempDir { dir ->
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\">" +
                "<w:body><w:p><m:oMath>${run("X⊕Y")}</m:oMath></w:p></w:body></w:document>"
        val input = docxWithDocumentXml(dir, "android_factory.docx", docXml)
        val output = File(dir, "android_factory_out.docx")

        val property = "javax.xml.parsers.SAXParserFactory"
        val previous = System.getProperty(property)
        val realFactory = SAXParserFactory.newInstance()
        FakeAndroidSaxParserFactory.reset(realFactory)
        System.setProperty(property, FakeAndroidSaxParserFactory::class.java.name)
        val outcome = try {
            DocxMath.preprocessDocxOutcome(input, output)
        } finally {
            if (previous == null) System.clearProperty(property) else System.setProperty(property, previous)
            val failed = FakeAndroidSaxParserFactory.deferredFailure
            val calls = FakeAndroidSaxParserFactory.factoryFeatureCalls
            FakeAndroidSaxParserFactory.clear()
            assertNull("factory feature creation must not be deferred-failed: $failed", failed)
            assertEquals("DocxMath must not call setFeature on SAXParserFactory", 0, calls)
        }
        assertEquals(DocxMathResult.CONVERTED, outcome.result)
        assertTrue(output.isFile && output.length() > 0L)
        val outXml = readDocumentXml(output)
        assertFalse(outXml.contains("oMath"))
        assertTrue(outXml.contains("X⊕Y"))
    }
}
