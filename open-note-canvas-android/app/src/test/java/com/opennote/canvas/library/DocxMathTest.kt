package com.opennote.canvas.library

import org.junit.Assert.assertArrayEquals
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

class DocxMathTest {

    private val mNs = "http://schemas.openxmlformats.org/officeDocument/2006/math"
    private val wNs = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val xmlNs = "http://www.w3.org/XML/1998/namespace"

    private fun parseXml(xml: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        return factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
    }

    private fun run(text: String): String = "<m:r><m:t>$text</m:t></m:r>"

    private fun omml(inner: String): String =
        DocxMath.ommlToText(parseXml("<m:oMath xmlns:m=\"$mNs\" xmlns:w=\"$wNs\">$inner</m:oMath>"))

    private fun frac(num: String, den: String): String =
        omml("<m:f><m:fPr><m:type m:val=\"bar\"/></m:fPr><m:num>${run(num)}</m:num><m:den>${run(den)}</m:den></m:f>")

    private fun acc(chr: String, base: String): String =
        omml("<m:acc><m:accPr><m:chr m:val=\"$chr\"/></m:accPr><m:e>${run(base)}</m:e></m:acc>")

    private fun bar(pos: String, base: String): String =
        omml("<m:bar><m:barPr><m:pos m:val=\"$pos\"/></m:barPr><m:e>${run(base)}</m:e></m:bar>")

    @Test
    fun runTextKeepsAllTextAndSkipsProperties() {
        val out = omml(
            "<m:r><m:rPr><m:sty m:val=\"p\"/><m:nor/></m:rPr><w:rPr><w:b/></w:rPr><m:t>p∨q</m:t></m:r>" +
                "<m:r><m:t xml:space=\"preserve\"> ∧ r</m:t></m:r>",
        )
        assertEquals("p∨q ∧ r", out)
    }

    @Test
    fun superscriptAndSubscriptPreferUnicode() {
        assertEquals(
            "x²",
            omml("<m:sSup><m:e>${run("x")}</m:e><m:sup>${run("2")}</m:sup></m:sSup>"),
        )
        assertEquals(
            "A₁",
            omml("<m:sSub><m:e>${run("A")}</m:e><m:sub>${run("1")}</m:sub></m:sSub>"),
        )
        assertEquals(
            "Cₙᵏ",
            omml(
                "<m:sSubSup><m:e>${run("C")}</m:e><m:sub>${run("n")}</m:sub>" +
                    "<m:sup>${run("k")}</m:sup></m:sSubSup>",
            ),
        )
        assertEquals(
            "xⁿ⁺¹",
            omml("<m:sSup><m:e>${run("x")}</m:e><m:sup>${run("n+1")}</m:sup></m:sSup>"),
        )
        assertEquals(
            "Xᵢ²",
            omml(
                "<m:sSubSup><m:e>${run("X")}</m:e><m:sub>${run("i")}</m:sub>" +
                    "<m:sup>${run("2")}</m:sup></m:sSubSup>",
            ),
        )
    }

    @Test
    fun scriptsFallBackToBracesWhenNotFullyMappable() {
        assertEquals(
            "x_{q}",
            omml("<m:sSub><m:e>${run("x")}</m:e><m:sub>${run("q")}</m:sub></m:sSub>"),
        )
        assertEquals(
            "x^{q+1}",
            omml("<m:sSup><m:e>${run("x")}</m:e><m:sup>${run("q+1")}</m:sup></m:sSup>"),
        )
        assertEquals(
            "X_{q}^{→}",
            omml(
                "<m:sSubSup><m:e>${run("X")}</m:e><m:sub>${run("q")}</m:sub>" +
                    "<m:sup>${run("→")}</m:sup></m:sSubSup>",
            ),
        )
        assertEquals(
            "ₙᵏX",
            omml("<m:sPre><m:sub>${run("n")}</m:sub><m:sup>${run("k")}</m:sup><m:e>${run("X")}</m:e></m:sPre>"),
        )
        assertEquals(
            "_{q}^{→}X",
            omml("<m:sPre><m:sub>${run("q")}</m:sub><m:sup>${run("→")}</m:sup><m:e>${run("X")}</m:e></m:sPre>"),
        )
    }

    @Test
    fun fractionsWrapOnlyNonSimpleParts() {
        assertEquals("x/2", frac("x", "2"))
        assertEquals("(p∧q)/(r∨s)", frac("p∧q", "r∨s"))
        assertEquals("1/(n+1)", frac("1", "n+1"))
        assertEquals("3.14/2", frac("3.14", "2"))
        assertEquals("(x+1)/(y-1)", frac("(x+1)", "y-1"))
    }

    @Test
    fun delimitersUseDefaultsOverridesAndEmptyValues() {
        assertEquals(
            "(a|b)",
            omml("<m:d><m:e>${run("a")}</m:e><m:e>${run("b")}</m:e></m:d>"),
        )
        assertEquals(
            "[a,b]",
            omml(
                "<m:d><m:dPr><m:begChr m:val=\"[\"/><m:sepChr m:val=\",\"/>" +
                    "<m:endChr m:val=\"]\"/></m:dPr><m:e>${run("a")}</m:e><m:e>${run("b")}</m:e></m:d>",
            ),
        )
        assertEquals(
            "|x|",
            omml(
                "<m:d><m:dPr><m:begChr m:val=\"|\"/><m:sepChr m:val=\"\"/>" +
                    "<m:endChr m:val=\"|\"/></m:dPr><m:e>${run("x")}</m:e></m:d>",
            ),
        )
        assertEquals(
            "xy",
            omml(
                "<m:d><m:dPr><m:begChr m:val=\"\"/><m:sepChr m:val=\"\"/>" +
                    "<m:endChr m:val=\"\"/></m:dPr><m:e>${run("x")}</m:e><m:e>${run("y")}</m:e></m:d>",
            ),
        )
        assertEquals(
            "(x∨y)",
            omml(
                "<m:d><m:dPr><m:begChr m:val=\"(\"/><m:sepChr m:val=\"\"/>" +
                    "<m:endChr m:val=\")\"/></m:dPr><m:e>${run("x∨y")}</m:e></m:d>",
            ),
        )
    }

    @Test
    fun radicalsHonorDegreeAndDegHide() {
        assertEquals(
            "√(x²)",
            omml(
                "<m:rad><m:radPr><m:degHide m:val=\"on\"/></m:radPr><m:deg/>" +
                    "<m:e><m:sSup><m:e>${run("x")}</m:e><m:sup>${run("2")}</m:sup></m:sSup></m:e></m:rad>",
            ),
        )
        assertEquals(
            "√[3](x)",
            omml(
                "<m:rad><m:radPr><m:degHide m:val=\"off\"/></m:radPr><m:deg>${run("3")}</m:deg>" +
                    "<m:e>${run("x")}</m:e></m:rad>",
            ),
        )
        assertEquals(
            "√[2](x)",
            omml("<m:rad><m:deg>${run("2")}</m:deg><m:e>${run("x")}</m:e></m:rad>"),
        )
        assertEquals(
            "√(x)",
            omml("<m:rad><m:radPr><m:degHide m:val=\"off\"/></m:radPr><m:deg/><m:e>${run("x")}</m:e></m:rad>"),
        )
    }

    @Test
    fun naryHandlesOperatorScriptsAndHiddenLimits() {
        assertEquals(
            "∑ₖ₌₀ⁿ a",
            omml(
                "<m:nary><m:naryPr><m:chr m:val=\"∑\"/><m:subHide m:val=\"off\"/>" +
                    "<m:supHide m:val=\"off\"/></m:naryPr><m:sub>${run("k=0")}</m:sub>" +
                    "<m:sup>${run("n")}</m:sup><m:e>${run("a")}</m:e></m:nary>",
            ),
        )
        assertEquals(
            "∫₀¹ f(x) dx",
            omml(
                "<m:nary><m:naryPr><m:chr m:val=\"∫\"/></m:naryPr><m:sub>${run("0")}</m:sub>" +
                    "<m:sup>${run("1")}</m:sup><m:e>${run("f(x) dx")}</m:e></m:nary>",
            ),
        )
        assertEquals(
            "∫ f(x) dx",
            omml(
                "<m:nary><m:naryPr><m:subHide m:val=\"on\"/><m:supHide m:val=\"1\"/></m:naryPr>" +
                    "<m:sub>${run("0")}</m:sub><m:sup>${run("1")}</m:sup><m:e>${run("f(x) dx")}</m:e></m:nary>",
            ),
        )
        assertEquals(
            "∑_{i≤n} a",
            omml(
                "<m:nary><m:naryPr><m:chr m:val=\"∑\"/><m:supHide m:val=\"true\"/></m:naryPr>" +
                    "<m:sub>${run("i≤n")}</m:sub><m:sup>${run("n")}</m:sup><m:e>${run("a")}</m:e></m:nary>",
            ),
        )
        assertEquals(
            "∫_{x→0} f(x)",
            omml(
                "<m:nary><m:naryPr><m:chr m:val=\"∫\"/><m:supHide m:val=\"on\"/></m:naryPr>" +
                    "<m:sub>${run("x→0")}</m:sub><m:e>${run("f(x)")}</m:e></m:nary>",
            ),
        )
    }

    @Test
    fun limitLowAndLimitUppAppendSubOrSuperscript() {
        assertEquals(
            "lim_{x→0}",
            omml("<m:limLow><m:e>${run("lim")}</m:e><m:lim>${run("x→0")}</m:lim></m:limLow>"),
        )
        assertEquals(
            "⋁_{i∈S}",
            omml("<m:limLow><m:e>${run("⋁")}</m:e><m:lim>${run("i∈S")}</m:lim></m:limLow>"),
        )
        assertEquals(
            "lim^{x→0}",
            omml("<m:limUpp><m:e>${run("lim")}</m:e><m:lim>${run("x→0")}</m:lim></m:limUpp>"),
        )
        assertEquals(
            "limₙ",
            omml("<m:limLow><m:e>${run("lim")}</m:e><m:lim>${run("n")}</m:lim></m:limLow>"),
        )
    }

    @Test
    fun accentsMapToCombiningMarksAndKeepUnknownAccents() {
        assertEquals("A\u0305", acc("‾", "A"))
        assertEquals("A\u0305B\u0305", acc("‾", "AB"))
        assertEquals("v\u20D7", acc("→", "v"))
        assertEquals("x\u0302", acc("^", "x"))
        assertEquals("y\u0303", acc("~", "y"))
        assertEquals("z*", acc("*", "z"))
        assertEquals(
            "A\u0305₁",
            omml(
                "<m:sSub><m:e><m:acc><m:accPr><m:chr m:val=\"‾\"/></m:accPr>" +
                    "<m:e>${run("A")}</m:e></m:acc></m:e><m:sub>${run("1")}</m:sub></m:sSub>",
            ),
        )
    }

    @Test
    fun barsApplyOverlineOrUnderlinePerCharacter() {
        assertEquals("A\u0305B\u0305", bar("top", "AB"))
        assertEquals("A\u0332B\u0332", bar("bot", "AB"))
        assertEquals("x\u0332", omml("<m:bar><m:e>${run("x")}</m:e></m:bar>"))
    }

    @Test
    fun matrixAndEquationArrayUseStableSeparators() {
        assertEquals(
            "[a, b; c, d]",
            omml(
                "<m:m><m:mPr><m:mcs><m:mc><m:mcPr><m:count m:val=\"2\"/></m:mcPr></m:mc>" +
                    "</m:mcs></m:mPr><m:mr><m:e>${run("a")}</m:e><m:e>${run("b")}</m:e></m:mr>" +
                    "<m:mr><m:e>${run("c")}</m:e><m:e>${run("d")}</m:e></m:mr></m:m>",
            ),
        )
        assertEquals(
            "p→q; ¬p∨q",
            omml(
                "<m:eqArr><m:eqArrPr><m:maxDist m:val=\"0\"/></m:eqArrPr>" +
                    "<m:e>${run("p→q")}</m:e><m:e>${run("¬p∨q")}</m:e></m:eqArr>",
            ),
        )
    }

    @Test
    fun funcGroupChrBoxBorderBoxAndPhantKeepContent() {
        assertEquals(
            "sinx",
            omml("<m:func><m:fName>${run("sin")}</m:fName><m:e>${run("x")}</m:e></m:func>"),
        )
        assertEquals(
            "a+b⏟",
            omml(
                "<m:groupChr><m:groupChrPr><m:chr m:val=\"⏟\"/><m:pos m:val=\"bot\"/>" +
                    "</m:groupChrPr><m:e>${run("a+b")}</m:e></m:groupChr>",
            ),
        )
        assertEquals("x", omml("<m:box><m:boxPr/><m:e>${run("x")}</m:e></m:box>"))
        assertEquals(
            "y",
            omml("<m:borderBox><m:borderBoxPr/><m:e>${run("y")}</m:e></m:borderBox>"),
        )
        assertEquals(
            "z",
            omml("<m:phant><m:phantPr><m:show m:val=\"0\"/></m:phantPr><m:e>${run("z")}</m:e></m:phant>"),
        )
    }

    @Test
    fun unknownElementsRecurseAndSkipPropertyChildren() {
        val out = omml(
            "<m:weird><m:weirdPr>${run("SKIP")}</m:weirdPr>${run("A")}" +
                "<m:inner><m:rPr><m:sty m:val=\"p\"/></m:rPr>${run("B")}</m:inner></m:weird>",
        )
        assertEquals("AB", out)
    }

    @Test
    fun oMathParaSkipsPropertiesAndConcatenatesChildMath() {
        val el = parseXml(
            "<m:oMathPara xmlns:m=\"$mNs\"><m:oMathParaPr><m:jc m:val=\"center\"/></m:oMathParaPr>" +
                "<m:oMath>${run("p∨(q∧r)")}</m:oMath><m:oMath>${run("=1")}</m:oMath></m:oMathPara>",
        )
        assertEquals("p∨(q∧r)=1", DocxMath.ommlToText(el))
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

    private fun readZip(file: File): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                out[entry.name] = zip.getInputStream(entry).use { it.readBytes() }
            }
        }
        return out
    }

    private fun <T> withTempDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("docxmath-test").toFile()
        return try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun preprocessReplacesOmmlAndPreservesOtherEntries() = withTempDir { dir ->
        val body =
            "<w:p><w:pPr><w:pStyle w:val=\"BodyText\"/></w:pPr>" +
                "<w:r><w:t xml:space=\"preserve\">设 </w:t></w:r>" +
                "<m:oMath><m:r><m:t>p</m:t></m:r><m:r><m:t>∨</m:t></m:r><m:r><m:t>(</m:t></m:r>" +
                "<m:r><m:t>q</m:t></m:r><m:r><m:t>∧</m:t></m:r><m:r><m:t>r</m:t></m:r><m:r><m:t>)</m:t></m:r></m:oMath>" +
                "<w:r><w:t xml:space=\"preserve\"> 且 </w:t></w:r>" +
                "<m:oMath><m:sSup><m:e>${run("x")}</m:e><m:sup>${run("2")}</m:sup></m:sSup></m:oMath>" +
                "<w:r><w:t xml:space=\"preserve\"> 为 </w:t></w:r>" +
                "<m:oMath><m:f><m:num>${run("1")}</m:num><m:den>${run("2")}</m:den></m:f></m:oMath></w:p>" +
                "<w:p><m:oMathPara><m:oMathParaPr><m:jc m:val=\"center\"/></m:oMathParaPr>" +
                "<m:oMath>${run("x")}</m:oMath><m:oMath>${run("=1")}</m:oMath></m:oMathPara></w:p>"
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body>$body</w:body></w:document>"
        val contentTypes =
            ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/></Types>").toByteArray(Charsets.UTF_8)
        val styles =
            ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:styles xmlns:w=\"$wNs\">" +
                "<w:style w:type=\"paragraph\" w:styleId=\"BodyText\"/></w:styles>").toByteArray(Charsets.UTF_8)
        val media = ByteArray(4096) { (it * 31 % 251).toByte() }
        val entries = linkedMapOf<String, ByteArray>(
            "[Content_Types].xml" to contentTypes,
            "word/document.xml" to docXml.toByteArray(Charsets.UTF_8),
            "word/styles.xml" to styles,
            "word/media/image1.bin" to media,
        )
        val input = zipFiles(dir, "in.docx", entries)
        val output = File(dir, "out.docx")

        assertTrue(DocxMath.preprocessDocx(input, output))
        assertTrue(output.isFile)
        assertTrue(output.length() > 0L)

        val inZip = readZip(input)
        val outZip = readZip(output)
        assertEquals(inZip.keys.toList(), outZip.keys.toList())
        assertArrayEquals(contentTypes, outZip["[Content_Types].xml"])
        assertArrayEquals(styles, outZip["word/styles.xml"])
        assertArrayEquals(media, outZip["word/media/image1.bin"])

        val outXml = String(outZip["word/document.xml"]!!, Charsets.UTF_8)
        assertFalse(outXml.contains("oMath"))
        assertTrue(outXml.contains("p∨(q∧r)"))
        assertTrue(outXml.contains("x²"))
        assertTrue(outXml.contains("1/2"))
        assertTrue(outXml.contains("x=1"))
        assertTrue(outXml.contains("xml:space=\"preserve\""))
        assertFalse(outXml.contains("\n  <"))

        val document = parseXml(outXml)
        assertEquals(0, document.getElementsByTagNameNS(mNs, "oMath").length)
        assertEquals(0, document.getElementsByTagNameNS(mNs, "oMathPara").length)
        val paragraphs = document.getElementsByTagNameNS(wNs, "p")
        assertEquals(2, paragraphs.length)
        assertEquals("设 p∨(q∧r) 且 x² 为 1/2", paragraphs.item(0).textContent)
        assertEquals("x=1", paragraphs.item(1).textContent)
        val tNodes = document.getElementsByTagNameNS(wNs, "t")
        var foundMathText = false
        for (i in 0 until tNodes.length) {
            val el = tNodes.item(i) as Element
            if (el.textContent == "p∨(q∧r)") {
                foundMathText = true
                assertEquals("preserve", el.getAttributeNS(xmlNs, "space"))
            }
        }
        assertTrue(foundMathText)
    }

    @Test
    fun preprocessSkipsDocxWithoutOmml() = withTempDir { dir ->
        val docXml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"$wNs\"><w:body>" +
                "<w:p><w:r><w:t>plain text mentioning oMath</w:t></w:r></w:p></w:body></w:document>"
        val input = zipFiles(
            dir,
            "plain.docx",
            linkedMapOf("word/document.xml" to docXml.toByteArray(Charsets.UTF_8)),
        )
        val output = File(dir, "plain_out.docx")
        val before = input.readBytes()

        assertFalse(DocxMath.preprocessDocx(input, output))
        assertFalse(output.exists())
        assertArrayEquals(before, input.readBytes())
    }

    @Test
    fun preprocessFallsBackOnBadZipBadXmlMissingDocumentAndDoctype() = withTempDir { dir ->
        val badZip = File(dir, "bad.docx").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
        val badZipOut = File(dir, "bad_out.docx")
        assertFalse(DocxMath.preprocessDocx(badZip, badZipOut))
        assertFalse(badZipOut.exists())

        val malformedXml =
            "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body>" +
                "<m:oMath><m:r><m:t>x</m:t></m:r></m:oMath>"
        val malformed = zipFiles(
            dir,
            "malformed.docx",
            linkedMapOf("word/document.xml" to malformedXml.toByteArray(Charsets.UTF_8)),
        )
        val malformedOut = File(dir, "malformed_out.docx")
        assertFalse(DocxMath.preprocessDocx(malformed, malformedOut))
        assertFalse(malformedOut.exists())

        val missing = zipFiles(
            dir,
            "missing.docx",
            linkedMapOf("word/styles.xml" to "<w:styles xmlns:w=\"$wNs\"/>".toByteArray(Charsets.UTF_8)),
        )
        val missingOut = File(dir, "missing_out.docx")
        assertFalse(DocxMath.preprocessDocx(missing, missingOut))
        assertFalse(missingOut.exists())

        val secret = File(dir, "secret.txt").apply { writeText("XXE_SECRET_TOKEN") }
        val xxeXml =
            "<?xml version=\"1.0\"?><!DOCTYPE w:document [<!ENTITY xxe SYSTEM \"${secret.toURI()}\">]>" +
                "<w:document xmlns:w=\"$wNs\" xmlns:m=\"$mNs\"><w:body><w:p><m:oMath><m:r><m:t>&xxe;</m:t>" +
                "</m:r></m:oMath></w:p></w:body></w:document>"
        val xxe = zipFiles(
            dir,
            "xxe.docx",
            linkedMapOf("word/document.xml" to xxeXml.toByteArray(Charsets.UTF_8)),
        )
        val xxeOut = File(dir, "xxe_out.docx")
        val xxeOk = DocxMath.preprocessDocx(xxe, xxeOut)
        assertFalse("DOCTYPE/XXE input must not be converted", xxeOk)
        assertFalse(xxeOut.exists())
    }

    @Test
    fun wordPreviewTempFileNamesAreSanitizedAndSeparated() {
        val dir = File("cache/library-preview")
        val original = wordPreviewTargetFile(dir, "folder/a:b", 1700000000000L)
        val math = wordMathPreviewTargetFile(dir, "folder/a:b", 1700000000000L)
        assertEquals(dir, original.parentFile)
        assertEquals("folder_a_b_1700000000000.docx", original.name)
        assertEquals(dir, math.parentFile)
        assertEquals("folder_a_b_1700000000000_math.docx", math.name)
        assertTrue(math.name.startsWith("folder_a_b_") && math.name.endsWith(".docx"))
    }

    @Test
    fun realSampleDocxPreprocessesToExpectedFormulaText() {
        val candidates = buildList {
            System.getenv("TEMP")?.let { add(File(it, "opencode/math_sample.docx")) }
            System.getenv("TMP")?.let { add(File(it, "opencode/math_sample.docx")) }
            System.getProperty("math.sample.docx")?.let { add(File(it)) }
            add(File("C:/Users/Administrator.CHINAMI-3NE749V/AppData/Local/Temp/opencode/math_sample.docx"))
        }
        val sample = candidates.firstOrNull { it.isFile } ?: return
        withTempDir { dir ->
            val output = File(dir, "math_sample_out.docx")
            val started = System.nanoTime()
            val ok = DocxMath.preprocessDocx(sample, output)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000L
            assertTrue("sample preprocess should succeed", ok)
            assertTrue(output.isFile)

            val inZip = readZip(sample)
            val outZip = readZip(output)
            assertEquals(inZip.keys.toList(), outZip.keys.toList())
            assertArrayEquals(inZip["word/styles.xml"], outZip["word/styles.xml"])
            assertArrayEquals(inZip["word/numbering.xml"], outZip["word/numbering.xml"])
            assertArrayEquals(inZip["word/media/rId29.png"], outZip["word/media/rId29.png"])

            val xml = String(outZip["word/document.xml"]!!, Charsets.UTF_8)
            assertFalse("converted XML must not contain oMath", xml.contains("oMath"))
            assertTrue(xml.contains("X⊕Y"))
            assertTrue(xml.contains("p∨(q∧r)"))
            assertTrue(xml.contains("(p↔r)∧(¬q∨s)"))
            assertTrue(xml.contains("¬(p∨(q→(r∧¬p)))→(r∨¬s)"))
            assertTrue(xml.contains("A\u0305₁"))
            assertTrue(xml.contains("∑ᵢ₌₁ᵐ"))
            assertTrue(xml.contains("√(x²)"))
            assertTrue(xml.contains("[1, 1, 1; 1, 1, 1; 1, 1, 1]"))
            assertTrue(xml.contains("(蕴含等值式); "))

            val doc = parseXml(xml)
            assertEquals(0, doc.getElementsByTagNameNS(mNs, "oMath").length)
            assertEquals(0, doc.getElementsByTagNameNS(mNs, "oMathPara").length)
            assertTrue(doc.getElementsByTagNameNS(wNs, "p").length > 100)

            println(
                "math_sample.docx preprocessed in ${elapsedMs}ms: in=${sample.length()}B " +
                    "out=${output.length()}B xml=${xml.length} chars",
            )
        }
    }
}
