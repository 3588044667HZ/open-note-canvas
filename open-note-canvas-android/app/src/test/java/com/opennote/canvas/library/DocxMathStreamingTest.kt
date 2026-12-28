package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

class DocxMathStreamingTest {

    private val mNs = "http://schemas.openxmlformats.org/officeDocument/2006/math"
    private val wNs = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    private fun parseXml(xml: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
    }

    private fun run(text: String): String = "<m:r><m:t>$text</m:t></m:r>"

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
        val dir = Files.createTempDirectory("docxmath-stream-test").toFile()
        return try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun preprocessResultDistinguishesNoMathConvertedAndFailed() = withTempDir { dir ->
        val plainXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"$wNs\"><w:body>" +
                "<w:p><w:r><w:t>plain text</w:t></w:r></w:p></w:body></w:document>"
        val plain = docxWithDocumentXml(dir, "plain.docx", plainXml)
        val plainOut = File(dir, "plain_out.docx")
        assertEquals(DocxMathResult.NO_MATH, DocxMath.preprocessDocxResult(plain, plainOut))
        assertFalse(plainOut.exists())
        assertFalse(DocxMath.preprocessDocx(plain, plainOut))
        assertFalse(plainOut.exists())

        val tokenOnlyXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"$wNs\"><w:body>" +
                "<w:p><w:r><w:t>mentions oMath in text only</w:t></w:r></w:p></w:body></w:document>"
        val tokenOnly = docxWithDocumentXml(dir, "token.docx", tokenOnlyXml)
        val tokenOut = File(dir, "token_out.docx")
        assertEquals(DocxMathResult.NO_MATH, DocxMath.preprocessDocxResult(tokenOnly, tokenOut))
        assertFalse(tokenOut.exists())

        val mathXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\">" +
                "<w:body><w:p><m:oMath>${run("x")}</m:oMath></w:p></w:body></w:document>"
        val math = docxWithDocumentXml(dir, "math.docx", mathXml)
        val mathOut = File(dir, "math_out.docx")
        assertEquals(DocxMathResult.CONVERTED, DocxMath.preprocessDocxResult(math, mathOut))
        assertTrue(mathOut.isFile)
        val mathOut2 = File(dir, "math_out2.docx")
        assertTrue(DocxMath.preprocessDocx(math, mathOut2))
        assertTrue(mathOut2.isFile)
        assertEquals(
            DocxMathResult.CONVERTED,
            preprocessDocxResult(math, File(dir, "math_out3.docx")),
        )

        val badZip = File(dir, "bad.docx").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val badOut = File(dir, "bad_out.docx")
        assertEquals(DocxMathResult.FAILED, DocxMath.preprocessDocxResult(badZip, badOut))
        assertFalse(badOut.exists())
        val badOut2 = File(dir, "bad_out2.docx").apply { writeText("stale") }
        assertEquals(DocxMathResult.FAILED, DocxMath.preprocessDocxResult(badZip, badOut2))
        assertFalse(badOut2.exists())

        val missingOut = File(dir, "missing_out.docx").apply { writeText("stale") }
        assertEquals(
            DocxMathResult.FAILED,
            DocxMath.preprocessDocxResult(File(dir, "does_not_exist.docx"), missingOut),
        )
        assertFalse(missingOut.exists())
    }

    @Test
    fun malformedXmlWithOMathReturnsFailedAndLeavesNoPartialOutput() = withTempDir { dir ->
        val malformedXml =
            "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body>" +
                "<w:p><m:oMath><m:r><m:t>x</m:t></m:r></m:oMath>" +
                "<w:r><w:t>unclosed"
        val input = docxWithDocumentXml(dir, "malformed.docx", malformedXml)
        val output = File(dir, "malformed_out.docx").apply { writeText("stale partial") }
        assertEquals(DocxMathResult.FAILED, DocxMath.preprocessDocxResult(input, output))
        assertFalse(output.exists())
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test
    fun alternateNamespacePrefixesAndNestedMathAreConvertedOnce() = withTempDir { dir ->
        val body =
            "<w:p><w:r><w:t xml:space=\"preserve\">前</w:t></w:r>" +
                "<m:oMath><m:r><m:t>a</m:t></m:r></m:oMath>" +
                "<w:r><w:t xml:space=\"preserve\">中</w:t></w:r>" +
                "<alt:oMath><alt:r><alt:t>b</alt:t></alt:r></alt:oMath>" +
                "<w:r><w:t xml:space=\"preserve\">后</w:t></w:r></w:p>" +
                "<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"dxa\"/>" +
                "<w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>" +
                "</w:tblBorders></w:tblPr><w:tblGrid><w:gridCol w:w=\"2500\"/>" +
                "<w:gridCol w:w=\"2500\"/></w:tblGrid><w:tr><w:tc><w:tcPr>" +
                "<w:tcW w:w=\"2500\" w:type=\"dxa\"/></w:tcPr><w:p>" +
                "<m:oMathPara><m:oMathParaPr><m:jc m:val=\"center\"/></m:oMathParaPr>" +
                "<m:oMath><m:r><m:t>x</m:t></m:r></m:oMath>" +
                "<m:oMath><m:r><m:t>=1</m:t></m:r></m:oMath></m:oMathPara>" +
                "</w:p></w:tc></w:tr></w:tbl>"
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\" xmlns:alt=\"$mNs\">" +
                "<w:body>$body</w:body></w:document>"
        val input = docxWithDocumentXml(dir, "ns.docx", docXml)
        val output = File(dir, "ns_out.docx")
        assertEquals(DocxMathResult.CONVERTED, DocxMath.preprocessDocxResult(input, output))

        val outXml = readDocumentXml(output)
        assertFalse(outXml.contains("oMath"))
        assertFalse(outXml.contains("oMathPara"))
        assertEquals(1, Regex("xmlns:m=").findAll(outXml).count())
        assertEquals(1, Regex("xmlns:alt=").findAll(outXml).count())
        assertEquals(1, Regex("xmlns:w=").findAll(outXml).count())
        assertTrue(outXml.contains("xml:space=\"preserve\""))

        val doc = parseXml(outXml)
        assertEquals(0, doc.getElementsByTagNameNS(mNs, "oMath").length)
        assertEquals(0, doc.getElementsByTagNameNS(mNs, "oMathPara").length)
        val paragraphs = doc.getElementsByTagNameNS(wNs, "p")
        assertEquals(2, paragraphs.length)
        assertEquals("前a中b后", paragraphs.item(0).textContent)
        assertEquals("x=1", paragraphs.item(1).textContent)

        val tblW = doc.getElementsByTagNameNS(wNs, "tblW").item(0) as Element
        assertEquals("5000", tblW.getAttributeNS(wNs, "w"))
        assertEquals("dxa", tblW.getAttributeNS(wNs, "type"))
        val top = doc.getElementsByTagNameNS(wNs, "top").item(0) as Element
        assertEquals("single", top.getAttributeNS(wNs, "val"))
        assertEquals("4", top.getAttributeNS(wNs, "sz"))
        val tcW = doc.getElementsByTagNameNS(wNs, "tcW").item(0) as Element
        assertEquals("2500", tcW.getAttributeNS(wNs, "w"))
    }

    @Test
    fun specialCharactersAreEscapedInTextAttributesAndFormulas() = withTempDir { dir ->
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body>" +
                "<w:p><w:r><w:t xml:space=\"preserve\">a &amp; b &lt; c &gt; d</w:t></w:r>" +
                "<m:oMath><m:r><m:t>1 &lt; 2 &amp;&amp; 3 &gt; 2</m:t></m:r></m:oMath>" +
                "<w:r><w:t xml:space=\"preserve\"> \"q\"</w:t></w:r></w:p>" +
                "<w:p><w:pPr><w:pStyle w:val=\"A&amp;B&quot;C\"/></w:pPr></w:p>" +
                "</w:body></w:document>"
        val input = docxWithDocumentXml(dir, "chars.docx", docXml)
        val output = File(dir, "chars_out.docx")
        assertEquals(DocxMathResult.CONVERTED, DocxMath.preprocessDocxResult(input, output))

        val outXml = readDocumentXml(output)
        assertTrue(outXml.contains("&lt;"))
        assertTrue(outXml.contains("&amp;"))
        assertTrue(outXml.contains("&gt;"))
        assertTrue(outXml.contains("A&amp;B&quot;C"))

        val doc = parseXml(outXml)
        val paragraphs = doc.getElementsByTagNameNS(wNs, "p")
        assertEquals(2, paragraphs.length)
        assertEquals("a & b < c > d1 < 2 && 3 > 2 \"q\"", paragraphs.item(0).textContent)
        val style = doc.getElementsByTagNameNS(wNs, "pStyle").item(0) as Element
        assertEquals("A&B\"C", style.getAttributeNS(wNs, "val"))
    }

    @Test
    fun multipleFormulasKeepDocumentOrder() = withTempDir { dir ->
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body><w:p>" +
                "<w:r><w:t>1.</w:t></w:r><m:oMath>${run("A")}</m:oMath>" +
                "<w:r><w:t> 2.</w:t></w:r><m:oMath>${run("B")}</m:oMath>" +
                "<w:r><w:t> 3.</w:t></w:r><m:oMath>${run("C")}</m:oMath>" +
                "</w:p></w:body></w:document>"
        val input = docxWithDocumentXml(dir, "order.docx", docXml)
        val output = File(dir, "order_out.docx")
        assertEquals(DocxMathResult.CONVERTED, DocxMath.preprocessDocxResult(input, output))

        val outXml = readDocumentXml(output)
        val doc = parseXml(outXml)
        val p = doc.getElementsByTagNameNS(wNs, "p").item(0) as Element
        assertEquals("1.A 2.B 3.C", p.textContent)
        assertTrue(outXml.indexOf(">A<") in 0 until outXml.indexOf(">B<"))
        assertTrue(outXml.indexOf(">B<") in 0 until outXml.indexOf(">C<"))
        val runs = doc.getElementsByTagNameNS(wNs, "r")
        assertEquals(6, runs.length)
    }
}
