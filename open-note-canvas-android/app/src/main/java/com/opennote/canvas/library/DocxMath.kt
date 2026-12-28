package com.opennote.canvas.library

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.XMLReader
import org.xml.sax.ext.LexicalHandler
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.StringReader
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.SAXParserFactory

enum class DocxMathResult { NO_MATH, CONVERTED, FAILED }

data class DocxMathOutcome(
    val result: DocxMathResult,
    val stage: String,
    val error: String? = null,
    val fallbackFormulas: Int = 0,
    val fallbackError: String? = null,
    val cause: Throwable? = null,
)

class MathAttr(
    val uri: String?,
    val localName: String,
    val qName: String,
    val value: String,
)

class MathNode(
    val uri: String?,
    val localName: String,
    val qName: String,
    val attrs: List<MathAttr>,
    val children: MutableList<MathNode> = ArrayList(),
    val text: StringBuilder = StringBuilder(),
)

object DocxMath {
    private const val MATH_NS = "http://schemas.openxmlformats.org/officeDocument/2006/math"
    private const val WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val XML_NS = "http://www.w3.org/XML/1998/namespace"
    private const val XMLNS_NS = "http://www.w3.org/2000/xmlns/"
    private const val NS_PREFIXES_FEATURE = "http://xml.org/sax/features/namespace-prefixes"
    private const val NAMESPACES_FEATURE = "http://xml.org/sax/features/namespaces"
    private const val LEXICAL_HANDLER_PROPERTY = "http://xml.org/sax/properties/lexical-handler"
    private const val DOCUMENT_ENTRY = "word/document.xml"
    private const val MAX_DOCUMENT_XML_BYTES = 64L * 1024L * 1024L
    private const val MAX_DIAGNOSTIC_CHARS = 600
    private const val COMBINING_OVERLINE = '\u0305'
    private const val COMBINING_UNDERLINE = '\u0332'

    internal var testParserHook: ((namespaceAware: Boolean, factory: SAXParserFactory, reader: XMLReader) -> Unit)? = null

    private val SUP_MAP: Map<Char, Char> = mapOf(
        '0' to '\u2070', '1' to '\u00B9', '2' to '\u00B2', '3' to '\u00B3', '4' to '\u2074',
        '5' to '\u2075', '6' to '\u2076', '7' to '\u2077', '8' to '\u2078', '9' to '\u2079',
        '+' to '\u207A', '-' to '\u207B', '\u2212' to '\u207B', '=' to '\u207C',
        '(' to '\u207D', ')' to '\u207E',
        'a' to '\u1D43', 'b' to '\u1D47', 'c' to '\u1D9C', 'd' to '\u1D48', 'e' to '\u1D49',
        'f' to '\u1DA0', 'g' to '\u1D4D', 'h' to '\u02B0', 'i' to '\u2071', 'j' to '\u02B2',
        'k' to '\u1D4F', 'l' to '\u02E1', 'm' to '\u1D50', 'n' to '\u207F', 'o' to '\u1D52',
        'p' to '\u1D56', 'r' to '\u02B3', 's' to '\u02E2', 't' to '\u1D57', 'u' to '\u1D58',
        'v' to '\u1D5B', 'w' to '\u02B7', 'x' to '\u02E3', 'y' to '\u02B8', 'z' to '\u1DBB',
        '\u03B2' to '\u1D5D', '\u03B3' to '\u1D5E', '\u03B4' to '\u1D5F',
        '\u03B8' to '\u1DBF', '\u03C6' to '\u1D60', '\u03C7' to '\u1D61',
    )

    private val SUB_MAP: Map<Char, Char> = mapOf(
        '0' to '\u2080', '1' to '\u2081', '2' to '\u2082', '3' to '\u2083', '4' to '\u2084',
        '5' to '\u2085', '6' to '\u2086', '7' to '\u2087', '8' to '\u2088', '9' to '\u2089',
        '+' to '\u208A', '-' to '\u208B', '\u2212' to '\u208B', '=' to '\u208C',
        '(' to '\u208D', ')' to '\u208E',
        'a' to '\u2090', 'e' to '\u2091', 'h' to '\u2095', 'i' to '\u1D62', 'j' to '\u2C7C',
        'k' to '\u2096', 'l' to '\u2097', 'm' to '\u2098', 'n' to '\u2099', 'o' to '\u2092',
        'p' to '\u209A', 'r' to '\u1D63', 's' to '\u209B', 't' to '\u209C', 'u' to '\u1D64',
        'v' to '\u1D65', 'x' to '\u2093',
        '\u03B2' to '\u1D66', '\u03B3' to '\u1D67', '\u03C1' to '\u1D68',
        '\u03C6' to '\u1D69', '\u03C7' to '\u1D6A',
    )

    private val SCRIPT_CHARS: Set<Int> =
        (SUP_MAP.values + SUB_MAP.values).map { it.code }.toSet()

    private val ACCENT_MAP: Map<String, Char> = mapOf(
        "\u203E" to COMBINING_OVERLINE,
        "\u00AF" to COMBINING_OVERLINE,
        "\u2014" to COMBINING_OVERLINE,
        "\u0305" to COMBINING_OVERLINE,
        "^" to '\u0302',
        "\u02C6" to '\u0302',
        "\u0302" to '\u0302',
        "~" to '\u0303',
        "\u02DC" to '\u0303',
        "\u0303" to '\u0303',
        "\u2192" to '\u20D7',
        "\u20D7" to '\u20D7',
        "\u02D9" to '\u0307',
        "\u0307" to '\u0307',
        "\u00A8" to '\u0308',
        "\u0308" to '\u0308',
        "\u00B4" to '\u0301',
        "\u0301" to '\u0301',
        "`" to '\u0300',
        "\u0300" to '\u0300',
        "\u02D8" to '\u0306',
        "\u0306" to '\u0306',
    )

    fun ommlToText(element: Element): String {
        val root = domToMathNode(element)
        val sb = StringBuilder()
        renderNode(root, sb)
        return sb.toString()
    }

    fun ommlToText(node: MathNode): String {
        val sb = StringBuilder()
        renderNode(node, sb)
        return sb.toString()
    }

    fun preprocessDocx(input: File, output: File): Boolean =
        preprocessDocxResult(input, output) == DocxMathResult.CONVERTED

    fun preprocessDocxResult(input: File, output: File): DocxMathResult =
        preprocessDocxOutcome(input, output).result

    fun preprocessDocxOutcome(input: File, output: File): DocxMathOutcome {
        var stage = "input"
        val samePath = try {
            input.canonicalFile == output.canonicalFile
        } catch (_: Exception) {
            input.absoluteFile == output.absoluteFile
        }
        try {
            if (!input.isFile || input.length() <= 0L) {
                runCatching { if (!samePath && output.exists()) output.delete() }
                return DocxMathOutcome(DocxMathResult.FAILED, "input", "input file is missing or empty")
            }
            if (!samePath) runCatching { if (output.exists()) output.delete() }

            stage = "zip-open"
            ZipFile(input).use { zip ->
                stage = "document-entry"
                val docEntry = findDocumentEntry(zip)
                if (docEntry == null || docEntry.isDirectory) {
                    return DocxMathOutcome(
                        DocxMathResult.FAILED,
                        "document-entry",
                        "word/document.xml entry not found",
                    )
                }
                if (docEntry.size > MAX_DOCUMENT_XML_BYTES) {
                    return DocxMathOutcome(
                        DocxMathResult.FAILED,
                        "document-size",
                        "word/document.xml size ${docEntry.size} exceeds $MAX_DOCUMENT_XML_BYTES bytes",
                    )
                }

                stage = "math-probe"
                val hasMathToken = try {
                    zip.getInputStream(docEntry).use { ins ->
                        containsAsciiStream(LimitedInputStream(ins, MAX_DOCUMENT_XML_BYTES), "oMath")
                    }
                } catch (t: Throwable) {
                    runCatching { if (!samePath && output.exists()) output.delete() }
                    return DocxMathOutcome(
                        DocxMathResult.FAILED,
                        "math-probe",
                        describeThrowable(t),
                        cause = t,
                    )
                }
                if (!hasMathToken) {
                    return DocxMathOutcome(DocxMathResult.NO_MATH, "no-math", null)
                }

                if (!samePath) output.parentFile?.mkdirs()
                val tempDoc = File(output.parentFile ?: File("."), "${output.name}.document.part")
                try {
                    stage = "transform"
                    val attempt1 = runTransformAttempt(
                        { zip.getInputStream(docEntry) },
                        tempDoc,
                        namespaceAware = true,
                    )
                    val chosen: AttemptResult
                    var attempt2: AttemptResult? = null
                    if (attempt1.ok) {
                        chosen = attempt1
                    } else {
                        runCatching { if (tempDoc.exists()) tempDoc.delete() }
                        stage = "transform"
                        attempt2 = runTransformAttempt(
                            { zip.getInputStream(docEntry) },
                            tempDoc,
                            namespaceAware = false,
                        )
                        chosen = attempt2
                    }
                    if (!chosen.ok) {
                        val detail = "namespaceAware=true: ${attempt1.error ?: "unknown error"}; " +
                            "namespaceAware=false: ${attempt2?.error ?: "not attempted"}"
                        runCatching { if (!samePath && output.exists()) output.delete() }
                        return DocxMathOutcome(
                            DocxMathResult.FAILED,
                            "transform",
                            detail,
                            fallbackFormulas = maxOf(attempt1.fallbackCount, attempt2?.fallbackCount ?: 0),
                            fallbackError = attempt1.fallbackError ?: attempt2?.fallbackError,
                            cause = attempt2?.cause ?: attempt1.cause,
                        )
                    }
                    if (chosen.mathCount == 0) {
                        runCatching { if (!samePath && output.exists()) output.delete() }
                        return DocxMathOutcome(DocxMathResult.NO_MATH, "no-math", null)
                    }

                    stage = "zip-write"
                    writeConvertedZip(zip, tempDoc, output)

                    stage = "output"
                    if (!output.isFile || output.length() <= 0L) {
                        runCatching { if (!samePath && output.exists()) output.delete() }
                        return DocxMathOutcome(
                            DocxMathResult.FAILED,
                            "output",
                            "converted output file is missing or empty",
                        )
                    }
                    return DocxMathOutcome(
                        DocxMathResult.CONVERTED,
                        "done",
                        null,
                        fallbackFormulas = chosen.fallbackCount,
                        fallbackError = chosen.fallbackError,
                    )
                } finally {
                    runCatching { if (tempDoc.exists()) tempDoc.delete() }
                }
            }
        } catch (t: Throwable) {
            runCatching { if (!samePath && output.exists()) output.delete() }
            return DocxMathOutcome(
                DocxMathResult.FAILED,
                stage,
                describeThrowable(t),
                cause = t,
            )
        }
    }

    private fun findDocumentEntry(zip: ZipFile): ZipEntry? {
        zip.getEntry(DOCUMENT_ENTRY)?.let { return it }
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            if (e.name.equals(DOCUMENT_ENTRY, ignoreCase = true)) return e
        }
        return null
    }

    private fun containsAsciiStream(input: InputStream, needle: String): Boolean {
        val n = needle.length
        if (n == 0) return true
        val first = needle[0].code.toByte()
        val buf = ByteArray(16 * 1024)
        var matched = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) return false
            for (i in 0 until read) {
                val b = buf[i]
                if (matched == 0) {
                    if (b == first) matched = 1
                } else if (b == needle[matched].code.toByte()) {
                    matched++
                    if (matched == n) return true
                } else {
                    matched = if (b == first) 1 else 0
                }
            }
        }
    }

    private fun writeConvertedZip(zip: ZipFile, convertedDoc: File, output: File) {
        FileOutputStream(output).use { fos ->
            ZipOutputStream(fos).use { zos ->
                var converted = false
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val newEntry = ZipEntry(entry.name)
                    runCatching { newEntry.time = entry.time }
                    zos.putNextEntry(newEntry)
                    if (entry.isDirectory) {
                        zos.closeEntry()
                        continue
                    }
                    if (entry.name.equals(DOCUMENT_ENTRY, ignoreCase = true)) {
                        FileInputStream(convertedDoc).use { ins -> copyStream(ins, zos) }
                        converted = true
                    } else {
                        zip.getInputStream(entry).use { ins -> copyStream(ins, zos) }
                    }
                    zos.closeEntry()
                }
                if (!converted) throw IOException("word/document.xml entry was not written")
            }
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            output.write(buf, 0, n)
        }
    }

    private data class AttemptResult(
        val ok: Boolean,
        val mathCount: Int = 0,
        val fallbackCount: Int = 0,
        val fallbackError: String? = null,
        val error: String? = null,
        val cause: Throwable? = null,
    )

    private fun runTransformAttempt(
        openInput: () -> InputStream,
        temp: File,
        namespaceAware: Boolean,
    ): AttemptResult {
        try {
            runCatching { if (temp.exists()) temp.delete() }
            var mathCount = 0
            var fallbackCount = 0
            var fallbackError: String? = null
            FileOutputStream(temp).use { fos ->
                val handler = StreamingDocumentHandler(fos, namespaceAware)
                val factory = try {
                    SAXParserFactory.newInstance().also { f ->
                        // Android's Harmony SAXParserFactory stores setFeature() calls and only
                        // validates them inside newSAXParser(), so an unsupported security
                        // feature (e.g. disallow-doctype-decl) would make parser creation fail.
                        // Configure only namespace awareness here; apply hardening features on
                        // the XMLReader after creation, where unsupported features can be
                        // ignored safely.
                        runCatching { f.isNamespaceAware = namespaceAware }
                    }
                } catch (t: Throwable) {
                    throw SAXException("Cannot create SAXParserFactory", t as? Exception ?: RuntimeException(t))
                }
                val parser = try {
                    factory.newSAXParser()
                } catch (t: Throwable) {
                    throw SAXException("Cannot create SAX parser", t as? Exception ?: RuntimeException(t))
                }
                val reader: XMLReader = try {
                    parser.xmlReader
                } catch (t: Throwable) {
                    throw SAXException("Cannot obtain XMLReader", t as? Exception ?: RuntimeException(t))
                }
                for ((feature, value) in SECURITY_FEATURES) {
                    runCatching { reader.setFeature(feature, value) }
                }
                runCatching { reader.setFeature(NAMESPACES_FEATURE, namespaceAware) }
                if (namespaceAware) {
                    runCatching { reader.setFeature(NS_PREFIXES_FEATURE, true) }
                }
                reader.contentHandler = handler
                reader.errorHandler = handler
                reader.entityResolver = handler
                reader.dtdHandler = handler
                runCatching { reader.setProperty(LEXICAL_HANDLER_PROPERTY, handler) }
                testParserHook?.invoke(namespaceAware, factory, reader)
                openInput().use { ins ->
                    val source = InputSource(LimitedInputStream(ins, MAX_DOCUMENT_XML_BYTES))
                    reader.parse(source)
                }
                handler.finish()
                mathCount = handler.mathCount
                fallbackCount = handler.fallbackCount
                fallbackError = handler.firstFallbackError
            }
            return AttemptResult(
                ok = true,
                mathCount = mathCount,
                fallbackCount = fallbackCount,
                fallbackError = fallbackError,
            )
        } catch (t: Throwable) {
            runCatching { if (temp.exists()) temp.delete() }
            return AttemptResult(ok = false, error = describeThrowable(t), cause = t)
        }
    }

    private fun describeThrowable(t: Throwable): String {
        val sb = StringBuilder()
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 4) {
            if (depth > 0) sb.append(" <- ")
            sb.append(cur.javaClass.name)
            val msg = cur.message
            if (!msg.isNullOrBlank()) {
                sb.append(": ").append(msg)
            }
            cur = cur.cause
            depth++
        }
        return boundDiagnostic(sb.toString())
    }

    private fun boundDiagnostic(value: String): String =
        if (value.length <= MAX_DIAGNOSTIC_CHARS) value else value.substring(0, MAX_DIAGNOSTIC_CHARS) + "..."

    private val SECURITY_FEATURES: List<Pair<String, Boolean>> = listOf(
        "http://apache.org/xml/features/disallow-doctype-decl" to true,
        "http://xml.org/sax/features/external-general-entities" to false,
        "http://xml.org/sax/features/external-parameter-entities" to false,
        "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
        "http://javax.xml.XMLConstants/feature/secure-processing" to true,
    )

    private class DocumentTooLargeException : IOException("document.xml exceeds size limit")

    private class LimitedInputStream(
        delegate: InputStream,
        private val maxBytes: Long,
    ) : FilterInputStream(delegate) {
        private var count = 0L

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) bump(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bump(n.toLong())
            return n
        }

        private fun bump(n: Long) {
            count += n
            if (count > maxBytes) throw DocumentTooLargeException()
        }
    }

    private class StreamingDocumentHandler(
        output: OutputStream,
        private val namespaceAware: Boolean,
    ) : DefaultHandler(), LexicalHandler {
        private val writer: Writer = BufferedWriter(
            OutputStreamWriter(output, Charsets.UTF_8),
            32 * 1024,
        )

        private val pendingDecls = ArrayList<Pair<String, String>>()
        private val nsMap = HashMap<String, String>()
        private val frames = ArrayList<Frame>()
        private val captureStack = ArrayList<MathNode>()
        private val captureApplied = ArrayList<List<Pair<String, String?>>>()

        var mathCount: Int = 0
            private set
        var fallbackCount: Int = 0
            private set
        var firstFallbackError: String? = null
            private set

        private data class Frame(
            val tagName: String,
            val uri: String?,
            val applied: List<Pair<String, String?>>,
        )

        private val capturing: Boolean
            get() = captureStack.isNotEmpty()

        fun finish() {
            writer.flush()
        }

        override fun startDocument() {
            writer.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        }

        override fun endDocument() {
            writer.flush()
        }

        override fun startPrefixMapping(prefix: String?, uri: String?) {
            if (capturing) return
            pendingDecls.add((prefix ?: "") to (uri ?: ""))
        }

        override fun endPrefixMapping(prefix: String?) {
        }

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            val rawQName = qName?.takeIf { it.isNotEmpty() } ?: ""
            val elemLocal = localName?.takeIf { it.isNotEmpty() }
                ?: rawQName.substringAfter(':').takeIf { it.isNotEmpty() }
                ?: rawQName
            val resolvedUri: String? = if (namespaceAware) {
                uri?.takeIf { it.isNotEmpty() }
            } else {
                resolveUriForElement(rawQName, nsMap)
            }

            val decls = ArrayList<Pair<String, String>>(pendingDecls.size + 4)
            decls.addAll(pendingDecls)
            for (i in 0 until attributes.length) {
                val aUri = attributes.getURI(i)
                val aQName = attributes.getQName(i)
                if (!isNamespaceDecl(aUri, aQName)) continue
                val qn = aQName?.takeIf { it.isNotEmpty() }
                    ?: attributes.getLocalName(i)
                    ?: ""
                val prefix = when {
                    qn == "xmlns" -> ""
                    qn.startsWith("xmlns:") -> qn.substringAfter(':')
                    else -> qn
                }
                if (decls.none { it.first == prefix }) {
                    decls.add(prefix to (attributes.getValue(i) ?: ""))
                }
            }
            pendingDecls.clear()

            val applied = ArrayList<Pair<String, String?>>(decls.size)
            val declXml = if (decls.isEmpty()) {
                ""
            } else {
                buildString {
                    for ((prefix, declUri) in decls) {
                        append(' ')
                        if (prefix.isEmpty()) append("xmlns") else append("xmlns:").append(prefix)
                        append("=\"").append(escapeAttr(declUri)).append('"')
                    }
                }
            }
            if (decls.isNotEmpty()) {
                for ((prefix, declUri) in decls) {
                    val old = nsMap.put(prefix, declUri)
                    applied.add(prefix to old)
                }
            }

            if (capturing) {
                val node = createMathNode(uri, localName, rawQName, attributes)
                captureStack.last().children.add(node)
                captureStack.add(node)
                captureApplied.add(applied)
                return
            }

            val parentUri = frames.lastOrNull()?.uri
            if (isMathRoot(resolvedUri, elemLocal, rawQName, parentUri)) {
                val node = createMathNode(uri, localName, rawQName, attributes)
                captureStack.add(node)
                captureApplied.add(applied)
                mathCount++
                return
            }

            val tag = resolveElementQName(resolvedUri, elemLocal, rawQName)
            writer.write("<")
            writer.write(tag)
            writer.write(declXml)
            for (i in 0 until attributes.length) {
                val aUri = attributes.getURI(i)
                val aLocal = attributes.getLocalName(i)
                val aQName = attributes.getQName(i)
                if (isNamespaceDecl(aUri, aQName)) continue
                val aName = resolveAttrName(aUri, aLocal, aQName)
                writer.write(" ")
                writer.write(aName)
                writer.write("=\"")
                writer.write(escapeAttr(attributes.getValue(i) ?: ""))
                writer.write("\"")
            }
            writer.write(">")
            frames.add(Frame(tag, resolvedUri, applied))
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            if (capturing) {
                val node = captureStack.removeAt(captureStack.size - 1)
                val applied = captureApplied.removeAt(captureApplied.size - 1)
                restoreApplied(applied)
                if (captureStack.isEmpty()) {
                    val text = renderWithFallback(node)
                    writer.write("<w:r><w:t xml:space=\"preserve\">")
                    writeEscapedString(text, writer)
                    writer.write("</w:t></w:r>")
                }
                return
            }
            if (frames.isEmpty()) return
            val frame = frames.removeAt(frames.size - 1)
            writer.write("</")
            writer.write(frame.tagName)
            writer.write(">")
            restoreApplied(frame.applied)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (length <= 0) return
            if (capturing) {
                captureStack.last().text.append(ch, start, length)
                return
            }
            writeEscapedText(ch, start, length, writer)
        }

        override fun ignorableWhitespace(ch: CharArray, start: Int, length: Int) {
            characters(ch, start, length)
        }

        override fun processingInstruction(target: String?, data: String?) {
            if (capturing) return
            if (target.isNullOrEmpty()) return
            writer.write("<?")
            writer.write(target)
            if (!data.isNullOrEmpty()) {
                writer.write(" ")
                writer.write(data)
            }
            writer.write("?>")
        }

        override fun comment(ch: CharArray, start: Int, length: Int) {
            if (capturing) return
            writer.write("<!--")
            writer.write(ch, start, length)
            writer.write("-->")
        }

        override fun warning(exception: SAXParseException) {
        }

        override fun error(exception: SAXParseException) {
            throw exception
        }

        override fun fatalError(exception: SAXParseException) {
            throw exception
        }

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
            InputSource(StringReader(""))

        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            throw SAXException("DOCTYPE is not allowed in document.xml")
        }

        override fun endDTD() {
        }

        override fun startEntity(name: String?) {
        }

        override fun endEntity(name: String?) {
        }

        override fun startCDATA() {
        }

        override fun endCDATA() {
        }

        private fun renderWithFallback(root: MathNode): String {
            return try {
                val sb = StringBuilder()
                renderNode(root, sb)
                sb.toString()
            } catch (t: Throwable) {
                fallbackCount++
                if (firstFallbackError == null) firstFallbackError = describeThrowable(t)
                collectMTText(root)
            }
        }

        private fun createMathNode(
            uriIn: String?,
            localNameIn: String?,
            rawQName: String,
            attributes: Attributes,
        ): MathNode {
            val local = localNameIn?.takeIf { it.isNotEmpty() }
                ?: rawQName.substringAfter(':').takeIf { it.isNotEmpty() }
                ?: rawQName
            val uri = if (namespaceAware) {
                uriIn?.takeIf { it.isNotEmpty() }
            } else {
                resolveUriForElement(rawQName, nsMap)
            }
            val attrs = ArrayList<MathAttr>(attributes.length)
            for (i in 0 until attributes.length) {
                val aQ = attributes.getQName(i) ?: ""
                val aLocalRaw = attributes.getLocalName(i) ?: ""
                val aUriRaw = attributes.getURI(i) ?: ""
                if (isNamespaceDecl(aUriRaw, aQ)) continue
                val aLocal: String
                val aUri: String?
                if (namespaceAware) {
                    aLocal = aLocalRaw.takeIf { it.isNotEmpty() }
                        ?: aQ.substringAfter(':').takeIf { it.isNotEmpty() }
                        ?: aQ
                    aUri = aUriRaw.takeIf { it.isNotEmpty() } ?: if (aQ.contains(':')) {
                        resolvePrefix(aQ.substringBefore(':'), nsMap)
                    } else {
                        null
                    }
                } else if (aQ.contains(':')) {
                    aLocal = aQ.substringAfter(':')
                    aUri = resolvePrefix(aQ.substringBefore(':'), nsMap)
                } else {
                    aLocal = aQ
                    aUri = null
                }
                if (aLocal.isEmpty() && aQ.isEmpty()) continue
                val name = aQ.takeIf { it.isNotEmpty() } ?: aLocal
                attrs.add(MathAttr(aUri, aLocal.takeIf { it.isNotEmpty() } ?: name, name, attributes.getValue(i) ?: ""))
            }
            return MathNode(uri, local, rawQName.takeIf { it.isNotEmpty() } ?: local, attrs)
        }

        private fun resolveUriForElement(qName: String, map: Map<String, String>): String? {
            return if (qName.contains(':')) {
                resolvePrefix(qName.substringBefore(':'), map)?.takeIf { it.isNotEmpty() }
            } else {
                map[""]?.takeIf { it.isNotEmpty() }
            }
        }

        private fun resolveElementQName(uri: String?, localName: String, qName: String): String {
            if (qName.isNotEmpty()) return qName
            val ln = localName
            if (uri.isNullOrEmpty()) return ln
            if (nsMap[""] == uri) return ln
            for ((prefix, mapped) in nsMap) {
                if (prefix.isNotEmpty() && mapped == uri) return "$prefix:$ln"
            }
            return ln
        }

        private fun resolveAttrName(uri: String?, localName: String?, qName: String?): String {
            if (!qName.isNullOrEmpty()) return qName
            val ln = localName ?: ""
            if (uri.isNullOrEmpty()) return ln
            if (uri == XML_NS) return "xml:$ln"
            for ((prefix, mapped) in nsMap) {
                if (prefix.isNotEmpty() && mapped == uri) return "$prefix:$ln"
            }
            return ln
        }

        private fun restoreApplied(applied: List<Pair<String, String?>>) {
            for (i in applied.indices.reversed()) {
                val (prefix, old) = applied[i]
                if (old == null) nsMap.remove(prefix) else nsMap.put(prefix, old)
            }
        }

        private fun isMathRoot(uri: String?, localName: String?, qName: String?, parentUri: String?): Boolean {
            if (uri != MATH_NS) return false
            val name = localName?.takeIf { it.isNotEmpty() }
                ?: qName?.substringAfter(':')?.takeIf { it.isNotEmpty() }
                ?: return false
            if (name == "oMathPara") return true
            return name == "oMath" && parentUri != MATH_NS
        }

        private fun isNamespaceDecl(uri: String?, qName: String?): Boolean =
            uri == XMLNS_NS || qName == "xmlns" || qName?.startsWith("xmlns:") == true
    }

    private fun resolvePrefix(prefix: String, map: Map<String, String>): String? {
        if (prefix == "xml") return XML_NS
        if (prefix == "xmlns") return XMLNS_NS
        return map[prefix]
    }

    private fun domToMathNode(root: Element): MathNode {
        fun create(el: Element): MathNode {
            val attrs = ArrayList<MathAttr>()
            val map = el.attributes
            for (i in 0 until map.length) {
                val a = map.item(i)
                val qn = a.nodeName ?: a.localName ?: ""
                if (qn == "xmlns" || qn.startsWith("xmlns:")) continue
                val an = a.namespaceURI?.takeIf { it.isNotEmpty() }
                val al = a.localName?.takeIf { it.isNotEmpty() } ?: qn.substringAfter(':')
                attrs.add(MathAttr(an, al, qn, a.nodeValue ?: ""))
            }
            val qn = el.tagName ?: el.nodeName ?: ""
            val ln = el.localName?.takeIf { it.isNotEmpty() } ?: qn.substringAfter(':')
            val uri = el.namespaceURI?.takeIf { it.isNotEmpty() }
            return MathNode(uri, ln, qn, attrs)
        }
        val rootNode = create(root)
        val stack = ArrayDeque<Pair<org.w3c.dom.Node, MathNode>>()
        stack.addLast(root to rootNode)
        while (stack.isNotEmpty()) {
            val (dom, kn) = stack.removeLast()
            var child = dom.firstChild
            while (child != null) {
                when (child.nodeType) {
                    Node.ELEMENT_NODE -> {
                        val ce = child as Element
                        val ck = create(ce)
                        kn.children.add(ck)
                        stack.addLast(ce to ck)
                    }
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                        kn.text.append(child.nodeValue ?: "")
                    }
                }
                child = child.nextSibling
            }
        }
        return rootNode
    }

    private fun renderNode(node: MathNode, out: StringBuilder) {
        val name = node.localName.ifEmpty { node.qName.substringAfter(':') }
        if (isProp(name)) return
        when (name) {
            "r" -> renderRun(node, out)
            "t" -> out.append(nodeText(node))
            "sSup" -> appendScript(
                base = childText(node, "e"),
                script = childText(node, "sup"),
                superscript = true,
                out = out,
            )
            "sSub" -> appendScript(
                base = childText(node, "e"),
                script = childText(node, "sub"),
                superscript = false,
                out = out,
            )
            "sSubSup" -> {
                out.append(childText(node, "e"))
                appendScriptPart(childText(node, "sub"), superscript = false, out = out)
                appendScriptPart(childText(node, "sup"), superscript = true, out = out)
            }
            "sPre" -> {
                appendScriptPart(childText(node, "sub"), superscript = false, out = out)
                appendScriptPart(childText(node, "sup"), superscript = true, out = out)
                out.append(childText(node, "e"))
            }
            "f" -> renderFraction(node, out)
            "d" -> renderDelimiter(node, out)
            "rad" -> renderRadical(node, out)
            "nary" -> renderNary(node, out)
            "limLow" -> appendScript(
                base = childText(node, "e"),
                script = childText(node, "lim"),
                superscript = false,
                out = out,
            )
            "limUpp" -> appendScript(
                base = childText(node, "e"),
                script = childText(node, "lim"),
                superscript = true,
                out = out,
            )
            "acc" -> renderAccent(node, out)
            "bar" -> renderBar(node, out)
            "m" -> renderMatrix(node, out)
            "eqArr" -> renderEqArray(node, out)
            "groupChr" -> renderGroupChr(node, out)
            else -> renderChildren(node, out)
        }
    }

    private fun renderRun(node: MathNode, out: StringBuilder) {
        for (child in node.children) {
            val name = child.localName.ifEmpty { child.qName.substringAfter(':') }
            if (!isProp(name)) {
                if (name == "t") {
                    out.append(nodeText(child))
                } else {
                    renderNode(child, out)
                }
            }
        }
    }

    private fun renderChildren(node: MathNode, out: StringBuilder) {
        for (child in node.children) {
            val name = child.localName.ifEmpty { child.qName.substringAfter(':') }
            if (!isProp(name)) renderNode(child, out)
        }
    }

    private fun renderFraction(node: MathNode, out: StringBuilder) {
        val num = childText(node, "num").trim()
        val den = childText(node, "den").trim()
        if (den.isEmpty()) {
            out.append(num)
            return
        }
        if (num.isEmpty()) {
            out.append('/')
            out.append(formatFractionPart(den))
            return
        }
        out.append(formatFractionPart(num))
        out.append('/')
        out.append(formatFractionPart(den))
    }

    private fun formatFractionPart(part: String): String {
        if (part.isEmpty()) return part
        if (isSimpleToken(part) || isEnclosed(part)) return part
        return "($part)"
    }

    private fun isSimpleToken(s: String): Boolean {
        if (s.isEmpty()) return false
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ok = Character.isLetterOrDigit(cp) ||
                cp == '.'.code ||
                cp == '\''.code ||
                cp == 0x2032 ||
                cp in SCRIPT_CHARS ||
                isCombiningMark(cp)
            if (!ok) return false
            i += Character.charCount(cp)
        }
        return true
    }

    private fun isEnclosed(s: String): Boolean {
        if (s.length < 2) return false
        val open = s[0]
        val close = when (open) {
            '(' -> ')'
            '[' -> ']'
            '{' -> '}'
            else -> return false
        }
        if (s[s.length - 1] != close) return false
        var depth = 0
        for (i in s.indices) {
            val c = s[i]
            if (c == open) {
                depth++
            } else if (c == close) {
                depth--
                if (depth == 0 && i != s.length - 1) return false
            }
        }
        return depth == 0
    }

    private fun renderDelimiter(node: MathNode, out: StringBuilder) {
        var begin = "("
        var end = ")"
        var sep = "|"
        val pr = childElement(node, "dPr")
        if (pr != null) {
            childAttr(pr, "begChr", "val")?.let { begin = it }
            childAttr(pr, "endChr", "val")?.let { end = it }
            childAttr(pr, "sepChr", "val")?.let { sep = it }
        }
        val items = elementChildren(node).filter { localName(it) == "e" }
        val texts = if (items.isNotEmpty()) {
            items.map { renderToString(it) }
        } else {
            elementChildren(node).filter { !isProp(localName(it)) }.map { renderToString(it) }
        }
        out.append(begin)
        out.append(texts.joinToString(sep))
        out.append(end)
    }

    private fun renderRadical(node: MathNode, out: StringBuilder) {
        val pr = childElement(node, "radPr")
        val degHideEl = pr?.let { childElement(it, "degHide") }
        val degHidden = degHideEl != null && onOff(attrValue(degHideEl, "val"))
        val deg = childText(node, "deg").trim()
        val base = childText(node, "e")
        out.append('\u221A')
        if (!degHidden && deg.isNotEmpty()) {
            out.append('[').append(deg).append(']')
        }
        out.append('(').append(base).append(')')
    }

    private fun renderNary(node: MathNode, out: StringBuilder) {
        var op = "\u222B"
        var subHidden = false
        var supHidden = false
        val pr = childElement(node, "naryPr")
        if (pr != null) {
            childAttr(pr, "chr", "val")?.let { op = it }
            childElement(pr, "subHide")?.let { subHidden = onOff(attrValue(it, "val")) }
            childElement(pr, "supHide")?.let { supHidden = onOff(attrValue(it, "val")) }
        }
        out.append(op)
        if (!subHidden) appendScriptPart(childText(node, "sub"), superscript = false, out = out)
        if (!supHidden) appendScriptPart(childText(node, "sup"), superscript = true, out = out)
        val body = childText(node, "e")
        if (body.isNotEmpty()) {
            out.append(' ')
            out.append(body)
        }
    }

    private fun renderAccent(node: MathNode, out: StringBuilder) {
        val pr = childElement(node, "accPr")
        val rawAccent = pr?.let { childAttr(it, "chr", "val") }
        val accent = rawAccent ?: "\u0302"
        val base = childText(node, "e")
        if (base.isEmpty()) return
        val combining = ACCENT_MAP[accent]
        if (combining != null) {
            applyCombining(base, combining, out)
        } else {
            out.append(base).append(accent)
        }
    }

    private fun renderBar(node: MathNode, out: StringBuilder) {
        val pr = childElement(node, "barPr")
        val pos = pr?.let { childAttr(it, "pos", "val") }
        val mark = if (pos.equals("top", ignoreCase = true)) COMBINING_OVERLINE else COMBINING_UNDERLINE
        val base = childText(node, "e")
        if (base.isEmpty()) return
        applyCombining(base, mark, out)
    }

    private fun renderMatrix(node: MathNode, out: StringBuilder) {
        val rows = elementChildren(node).filter { localName(it) == "mr" }
        if (rows.isEmpty()) {
            renderChildren(node, out)
            return
        }
        out.append('[')
        for ((ri, row) in rows.withIndex()) {
            if (ri > 0) out.append("; ")
            val cells = elementChildren(row).filter { localName(it) == "e" }
            if (cells.isNotEmpty()) {
                for ((ci, cell) in cells.withIndex()) {
                    if (ci > 0) out.append(", ")
                    out.append(renderToString(cell))
                }
            } else {
                renderChildren(row, out)
            }
        }
        out.append(']')
    }

    private fun renderEqArray(node: MathNode, out: StringBuilder) {
        val lines = elementChildren(node)
            .filter { localName(it) == "e" }
            .map { renderToString(it) }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            renderChildren(node, out)
            return
        }
        out.append(lines.joinToString("; "))
    }

    private fun renderGroupChr(node: MathNode, out: StringBuilder) {
        val pr = childElement(node, "groupChrPr")
        val chrEl = pr?.let { childElement(it, "chr") }
        val chr = if (chrEl == null) "\u23DF" else (attrValue(chrEl, "val") ?: "\u23DF")
        val base = childText(node, "e")
        out.append(base)
        if (chr.isNotEmpty()) out.append(chr)
    }

    private fun appendScript(base: String, script: String, superscript: Boolean, out: StringBuilder) {
        out.append(base)
        appendScriptPart(script, superscript, out)
    }

    private fun appendScriptPart(script: String, superscript: Boolean, out: StringBuilder) {
        if (script.isBlank()) return
        val map = if (superscript) SUP_MAP else SUB_MAP
        val mapped = StringBuilder(script.length)
        var allMapped = true
        for (ch in script) {
            val m = map[ch]
            if (m == null) {
                allMapped = false
                break
            }
            mapped.append(m)
        }
        if (allMapped) {
            out.append(mapped)
        } else {
            out.append(if (superscript) "^{" else "_{").append(script).append('}')
        }
    }

    private fun applyCombining(base: String, mark: Char, out: StringBuilder) {
        if (base.isEmpty()) return
        var applied = false
        var i = 0
        while (i < base.length) {
            val cp = base.codePointAt(i)
            out.appendCodePoint(cp)
            if (!Character.isWhitespace(cp) && !isCombiningMark(cp)) {
                out.append(mark)
                applied = true
            }
            i += Character.charCount(cp)
        }
        if (!applied) out.append(mark)
    }

    private fun isCombiningMark(cp: Int): Boolean {
        val type = Character.getType(cp)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun renderToString(node: MathNode): String {
        val sb = StringBuilder()
        renderNode(node, sb)
        return sb.toString()
    }

    private fun nodeText(root: MathNode): String {
        if (root.children.isEmpty()) return root.text.toString()
        val sb = StringBuilder(root.text)
        val stack = ArrayDeque<MathNode>()
        for (i in root.children.indices.reversed()) stack.addLast(root.children[i])
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            sb.append(n.text)
            for (i in n.children.indices.reversed()) stack.addLast(n.children[i])
        }
        return sb.toString()
    }

    private fun collectMTText(root: MathNode): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<MathNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (n.localName == "t" && (n.uri == MATH_NS || n.uri.isNullOrEmpty())) {
                sb.append(nodeText(n))
            } else {
                for (i in n.children.indices.reversed()) stack.addLast(n.children[i])
            }
        }
        return sb.toString()
    }

    private fun childText(node: MathNode, name: String): String {
        val child = childElement(node, name) ?: return ""
        return renderToString(child)
    }

    private fun elementChildren(node: MathNode): List<MathNode> = node.children

    private fun childElement(node: MathNode, name: String): MathNode? {
        for (child in node.children) {
            if (localName(child) == name) return child
        }
        return null
    }

    private fun localName(node: MathNode): String =
        node.localName.ifEmpty { node.qName.substringAfter(':') }

    private fun isProp(name: String): Boolean = name.length > 2 && name.endsWith("Pr")

    private fun attrValue(node: MathNode, name: String): String? {
        for (a in node.attrs) {
            if (a.uri == MATH_NS && attrLocalMatches(a, name)) return a.value
        }
        for (a in node.attrs) {
            if (a.qName == name || a.qName == "m:$name") return a.value
        }
        for (a in node.attrs) {
            if (a.uri.isNullOrEmpty() && attrLocalMatches(a, name)) return a.value
        }
        return null
    }

    private fun attrLocalMatches(a: MathAttr, name: String): Boolean =
        a.localName == name || a.qName == name || a.qName.endsWith(":$name")

    private fun childAttr(parent: MathNode, childName: String, attr: String): String? {
        val child = childElement(parent, childName) ?: return null
        return attrValue(child, attr)
    }

    private fun onOff(value: String?): Boolean {
        if (value == null) return true
        return when (value.trim().lowercase()) {
            "", "1", "on", "true", "yes" -> true
            else -> false
        }
    }

    private fun escapeAttr(value: String): String {
        var needs = false
        for (c in value) {
            if (c == '&' || c == '<' || c == '>' || c == '"' || c == '\t' || c == '\n' || c == '\r') {
                needs = true
                break
            }
        }
        if (!needs) return value
        val sb = StringBuilder(value.length + 16)
        for (c in value) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\t' -> sb.append("&#9;")
                '\n' -> sb.append("&#10;")
                '\r' -> sb.append("&#13;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun writeEscapedString(value: String, out: Writer) {
        var chunkStart = 0
        for (i in value.indices) {
            val c = value[i]
            val rep = when (c) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '\r' -> "&#13;"
                else -> null
            }
            if (rep != null) {
                if (i > chunkStart) out.write(value, chunkStart, i - chunkStart)
                out.write(rep)
                chunkStart = i + 1
            }
        }
        if (chunkStart < value.length) out.write(value, chunkStart, value.length - chunkStart)
    }

    private fun writeEscapedText(ch: CharArray, start: Int, length: Int, out: Writer) {
        val end = start + length
        var chunkStart = start
        var i = start
        while (i < end) {
            val c = ch[i]
            val rep = when (c) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '\r' -> "&#13;"
                else -> null
            }
            if (rep != null) {
                if (i > chunkStart) out.write(ch, chunkStart, i - chunkStart)
                out.write(rep)
                chunkStart = i + 1
            }
            i++
        }
        if (chunkStart < end) out.write(ch, chunkStart, end - chunkStart)
    }
}

fun ommlToText(element: Element): String = DocxMath.ommlToText(element)

fun ommlToText(node: MathNode): String = DocxMath.ommlToText(node)

fun preprocessDocx(input: File, output: File): Boolean = DocxMath.preprocessDocx(input, output)

fun preprocessDocxResult(input: File, output: File): DocxMathResult =
    DocxMath.preprocessDocxResult(input, output)

fun preprocessDocxOutcome(input: File, output: File): DocxMathOutcome =
    DocxMath.preprocessDocxOutcome(input, output)

