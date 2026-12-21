package com.opennote.canvas.library

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

object DocxMath {
    private const val MATH_NS = "http://schemas.openxmlformats.org/officeDocument/2006/math"
    private const val WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val XML_NS = "http://www.w3.org/XML/1998/namespace"
    private const val DOCUMENT_ENTRY = "word/document.xml"
    private const val MAX_DOCUMENT_XML_BYTES = 64L * 1024L * 1024L
    private const val COMBINING_OVERLINE = '\u0305'
    private const val COMBINING_UNDERLINE = '\u0332'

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
        val sb = StringBuilder()
        renderElement(element, sb)
        return sb.toString()
    }

    fun preprocessDocx(input: File, output: File): Boolean {
        if (!input.isFile || input.length() <= 0L) return false
        val samePath = try {
            input.canonicalFile == output.canonicalFile
        } catch (_: Exception) {
            input.absoluteFile == output.absoluteFile
        }
        if (!samePath) runCatching { if (output.exists()) output.delete() }
        return try {
            ZipFile(input).use { zip ->
                val docEntry = findDocumentEntry(zip) ?: return false
                if (docEntry.isDirectory) return false
                val xmlBytes = readLimited(zip.getInputStream(docEntry), docEntry.size, MAX_DOCUMENT_XML_BYTES)
                    ?: return false
                if (!containsAscii(xmlBytes, "oMath")) return false
                val transformed = transformDocumentXml(xmlBytes) ?: return false
                if (!samePath) output.parentFile?.mkdirs()
                ZipOutputStream(FileOutputStream(output)).use { zos ->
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
                            zos.write(transformed)
                        } else {
                            zip.getInputStream(entry).use { ins ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val n = ins.read(buf)
                                    if (n < 0) break
                                    zos.write(buf, 0, n)
                                }
                            }
                        }
                        zos.closeEntry()
                    }
                }
                if (!output.isFile || output.length() <= 0L) {
                    runCatching { if (!samePath) output.delete() }
                    false
                } else {
                    true
                }
            }
        } catch (_: Throwable) {
            runCatching { if (!samePath && output.exists()) output.delete() }
            false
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

    private fun readLimited(input: InputStream, expectedSize: Long, maxBytes: Long): ByteArray? {
        input.use { ins ->
            val initial = if (expectedSize in 1..maxBytes) expectedSize.toInt() else 16 * 1024
            val out = ByteArrayOutputStream(initial)
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) return null
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    private fun containsAscii(bytes: ByteArray, needle: String): Boolean {
        val n = needle.length
        if (n == 0) return true
        if (bytes.size < n) return false
        val first = needle[0].code.toByte()
        val limit = bytes.size - n
        var i = 0
        while (i <= limit) {
            if (bytes[i] == first) {
                var j = 1
                while (j < n && bytes[i + j] == needle[j].code.toByte()) j++
                if (j == n) return true
            }
            i++
        }
        return false
    }

    private fun transformDocumentXml(xmlBytes: ByteArray): ByteArray? {
        val doc = parseXmlSecure(xmlBytes) ?: return null
        val root = doc.documentElement ?: return null
        val mathRoots = ArrayList<Element>(1024)
        collectMathRoots(root, mathRoots)
        if (mathRoots.isEmpty()) return null
        for (mathRoot in mathRoots) {
            val parent = mathRoot.parentNode ?: continue
            val text = ommlToText(mathRoot)
            val run = doc.createElementNS(WORD_NS, "w:r")
            val t = doc.createElementNS(WORD_NS, "w:t")
            t.setAttributeNS(XML_NS, "xml:space", "preserve")
            t.appendChild(doc.createTextNode(text))
            run.appendChild(t)
            parent.replaceChild(run, mathRoot)
        }
        return serializeXml(doc)
    }

    private fun collectMathRoots(el: Element, out: MutableList<Element>) {
        if (el.namespaceURI == MATH_NS) {
            val name = localName(el)
            if (name == "oMathPara") {
                out.add(el)
                return
            }
            if (name == "oMath") {
                val parent = el.parentNode
                if (parent !is Element || parent.namespaceURI != MATH_NS) {
                    out.add(el)
                    return
                }
            }
        }
        var child = el.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) collectMathRoots(child as Element, out)
            child = child.nextSibling
        }
    }

    private fun parseXmlSecure(xmlBytes: ByteArray): Document? {
        return try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.isValidating = false
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { factory.setFeature("http://javax.xml.XMLConstants/feature/secure-processing", true) }
            runCatching { factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
            runCatching { factory.isXIncludeAware = false }
            runCatching { factory.isExpandEntityReferences = false }
            val builder = factory.newDocumentBuilder()
            runCatching { builder.setEntityResolver { _, _ -> InputSource(StringReader("")) } }
            builder.setErrorHandler(object : ErrorHandler {
                override fun warning(exception: SAXParseException) {}
                override fun error(exception: SAXParseException) {
                    throw exception
                }

                override fun fatalError(exception: SAXParseException) {
                    throw exception
                }
            })
            builder.parse(ByteArrayInputStream(xmlBytes))
        } catch (_: Exception) {
            null
        }
    }

    private fun serializeXml(doc: Document): ByteArray? {
        return try {
            val factory = TransformerFactory.newInstance()
            runCatching { factory.setFeature("http://javax.xml.XMLConstants/feature/secure-processing", true) }
            val transformer = factory.newTransformer()
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            transformer.setOutputProperty(OutputKeys.METHOD, "xml")
            transformer.setOutputProperty(OutputKeys.INDENT, "no")
            runCatching { transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "0") }
            val out = ByteArrayOutputStream(1024 * 1024)
            transformer.transform(DOMSource(doc), StreamResult(out))
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun renderElement(el: Element, out: StringBuilder) {
        val name = localName(el)
        if (isProp(name)) return
        when (name) {
            "r" -> renderRun(el, out)
            "t" -> out.append(el.textContent ?: "")
            "sSup" -> appendScript(
                base = childText(el, "e"),
                script = childText(el, "sup"),
                superscript = true,
                out = out,
            )
            "sSub" -> appendScript(
                base = childText(el, "e"),
                script = childText(el, "sub"),
                superscript = false,
                out = out,
            )
            "sSubSup" -> {
                out.append(childText(el, "e"))
                appendScriptPart(childText(el, "sub"), superscript = false, out = out)
                appendScriptPart(childText(el, "sup"), superscript = true, out = out)
            }
            "sPre" -> {
                appendScriptPart(childText(el, "sub"), superscript = false, out = out)
                appendScriptPart(childText(el, "sup"), superscript = true, out = out)
                out.append(childText(el, "e"))
            }
            "f" -> renderFraction(el, out)
            "d" -> renderDelimiter(el, out)
            "rad" -> renderRadical(el, out)
            "nary" -> renderNary(el, out)
            "limLow" -> appendScript(
                base = childText(el, "e"),
                script = childText(el, "lim"),
                superscript = false,
                out = out,
            )
            "limUpp" -> appendScript(
                base = childText(el, "e"),
                script = childText(el, "lim"),
                superscript = true,
                out = out,
            )
            "acc" -> renderAccent(el, out)
            "bar" -> renderBar(el, out)
            "m" -> renderMatrix(el, out)
            "eqArr" -> renderEqArray(el, out)
            "groupChr" -> renderGroupChr(el, out)
            else -> renderChildren(el, out)
        }
    }

    private fun renderRun(el: Element, out: StringBuilder) {
        var child = el.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                val c = child as Element
                val name = localName(c)
                if (!isProp(name)) {
                    if (name == "t") {
                        out.append(c.textContent ?: "")
                    } else {
                        renderElement(c, out)
                    }
                }
            }
            child = child.nextSibling
        }
    }

    private fun renderChildren(el: Element, out: StringBuilder) {
        var child = el.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                val c = child as Element
                if (!isProp(localName(c))) renderElement(c, out)
            }
            child = child.nextSibling
        }
    }

    private fun renderFraction(el: Element, out: StringBuilder) {
        val num = childText(el, "num").trim()
        val den = childText(el, "den").trim()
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

    private fun renderDelimiter(el: Element, out: StringBuilder) {
        var begin = "("
        var end = ")"
        var sep = "|"
        val pr = childElement(el, "dPr")
        if (pr != null) {
            childAttr(pr, "begChr", "val")?.let { begin = it }
            childAttr(pr, "endChr", "val")?.let { end = it }
            childAttr(pr, "sepChr", "val")?.let { sep = it }
        }
        val items = elementChildren(el).filter { localName(it) == "e" }
        val texts = if (items.isNotEmpty()) {
            items.map { ommlToText(it) }
        } else {
            elementChildren(el).filter { !isProp(localName(it)) }.map { ommlToText(it) }
        }
        out.append(begin)
        out.append(texts.joinToString(sep))
        out.append(end)
    }

    private fun renderRadical(el: Element, out: StringBuilder) {
        val pr = childElement(el, "radPr")
        val degHideEl = pr?.let { childElement(it, "degHide") }
        val degHidden = degHideEl != null && onOff(attrValue(degHideEl, "val"))
        val deg = childText(el, "deg").trim()
        val base = childText(el, "e")
        out.append('\u221A')
        if (!degHidden && deg.isNotEmpty()) {
            out.append('[').append(deg).append(']')
        }
        out.append('(').append(base).append(')')
    }

    private fun renderNary(el: Element, out: StringBuilder) {
        var op = "\u222B"
        var subHidden = false
        var supHidden = false
        val pr = childElement(el, "naryPr")
        if (pr != null) {
            childAttr(pr, "chr", "val")?.let { op = it }
            childElement(pr, "subHide")?.let { subHidden = onOff(attrValue(it, "val")) }
            childElement(pr, "supHide")?.let { supHidden = onOff(attrValue(it, "val")) }
        }
        out.append(op)
        if (!subHidden) appendScriptPart(childText(el, "sub"), superscript = false, out = out)
        if (!supHidden) appendScriptPart(childText(el, "sup"), superscript = true, out = out)
        val body = childText(el, "e")
        if (body.isNotEmpty()) {
            out.append(' ')
            out.append(body)
        }
    }

    private fun renderAccent(el: Element, out: StringBuilder) {
        val pr = childElement(el, "accPr")
        val rawAccent = pr?.let { childAttr(it, "chr", "val") }
        val accent = rawAccent ?: "\u0302"
        val base = childText(el, "e")
        if (base.isEmpty()) return
        val combining = ACCENT_MAP[accent]
        if (combining != null) {
            applyCombining(base, combining, out)
        } else {
            out.append(base).append(accent)
        }
    }

    private fun renderBar(el: Element, out: StringBuilder) {
        val pr = childElement(el, "barPr")
        val pos = pr?.let { childAttr(it, "pos", "val") }
        val mark = if (pos.equals("top", ignoreCase = true)) COMBINING_OVERLINE else COMBINING_UNDERLINE
        val base = childText(el, "e")
        if (base.isEmpty()) return
        applyCombining(base, mark, out)
    }

    private fun renderMatrix(el: Element, out: StringBuilder) {
        val rows = elementChildren(el).filter { localName(it) == "mr" }
        if (rows.isEmpty()) {
            renderChildren(el, out)
            return
        }
        out.append('[')
        for ((ri, row) in rows.withIndex()) {
            if (ri > 0) out.append("; ")
            val cells = elementChildren(row).filter { localName(it) == "e" }
            if (cells.isNotEmpty()) {
                for ((ci, cell) in cells.withIndex()) {
                    if (ci > 0) out.append(", ")
                    out.append(ommlToText(cell))
                }
            } else {
                renderChildren(row, out)
            }
        }
        out.append(']')
    }

    private fun renderEqArray(el: Element, out: StringBuilder) {
        val lines = elementChildren(el)
            .filter { localName(it) == "e" }
            .map { ommlToText(it) }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            renderChildren(el, out)
            return
        }
        out.append(lines.joinToString("; "))
    }

    private fun renderGroupChr(el: Element, out: StringBuilder) {
        val pr = childElement(el, "groupChrPr")
        val chrEl = pr?.let { childElement(it, "chr") }
        val chr = if (chrEl == null) "\u23DF" else (attrValue(chrEl, "val") ?: "\u23DF")
        val base = childText(el, "e")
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

    private fun childText(el: Element, name: String): String {
        val child = childElement(el, name) ?: return ""
        return ommlToText(child)
    }

    private fun elementChildren(el: Element): List<Element> {
        val out = ArrayList<Element>()
        var child = el.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) out.add(child as Element)
            child = child.nextSibling
        }
        return out
    }

    private fun childElement(el: Element, name: String): Element? {
        var child = el.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                val c = child as Element
                if (localName(c) == name) return c
            }
            child = child.nextSibling
        }
        return null
    }

    private fun localName(el: Element): String = el.localName ?: el.tagName.substringAfter(':')

    private fun isProp(name: String): Boolean = name.length > 2 && name.endsWith("Pr")

    private fun attrValue(el: Element, name: String): String? {
        if (el.hasAttributeNS(MATH_NS, name)) return el.getAttributeNS(MATH_NS, name)
        if (el.hasAttribute(name)) return el.getAttribute(name)
        val prefixed = "m:$name"
        if (el.hasAttribute(prefixed)) return el.getAttribute(prefixed)
        return null
    }

    private fun childAttr(parent: Element, childName: String, attr: String): String? {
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
}

fun ommlToText(element: Element): String = DocxMath.ommlToText(element)

fun preprocessDocx(input: File, output: File): Boolean = DocxMath.preprocessDocx(input, output)
