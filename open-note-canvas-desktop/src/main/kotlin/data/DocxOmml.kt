package data

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

internal fun localNameOf(node: Node): String {
    val ln = runCatching { node.localName }.getOrNull()
    if (!ln.isNullOrEmpty()) return ln
    val name = runCatching { node.nodeName }.getOrNull().orEmpty()
    val idx = name.indexOf(':')
    return if (idx >= 0) name.substring(idx + 1) else name
}

internal fun attrByLocalName(el: Element, name: String): String? {
    val attrs = runCatching { el.attributes }.getOrNull() ?: return null
    for (i in 0 until attrs.length) {
        val a = runCatching { attrs.item(i) }.getOrNull() ?: continue
        val ln = runCatching { a.localName }.getOrNull()
        val nn = runCatching { a.nodeName }.getOrNull().orEmpty()
        val matches = ln == name || nn == name || nn == "w:$name" || nn == "m:$name" ||
            (ln == null && nn.substringAfter(':', nn) == name)
        if (matches) return runCatching { a.nodeValue }.getOrNull() ?: ""
    }
    return null
}

internal fun parseXmlSecure(xml: String): Document {
    val factory = DocumentBuilderFactory.newInstance()
    factory.isNamespaceAware = true
    factory.isValidating = false
    factory.isExpandEntityReferences = false
    runCatching { factory.isXIncludeAware = false }
    runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
    runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
    runCatching { factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "") }
    runCatching { factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
    val builder = factory.newDocumentBuilder()
    return builder.parse(InputSource(StringReader(xml)))
}

/**
 * Linearizes OOXML math (OMML, namespace http://schemas.openxmlformats.org/officeDocument/2006/math)
 * into readable, searchable Unicode text. It never executes external content and preserves every
 * math token, including unknown elements.
 */
object DocxOmml {
    const val MATH_NS: String = "http://schemas.openxmlformats.org/officeDocument/2006/math"
    const val WORD_NS: String = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    fun linearizeXml(xml: String): String = linearize(parseXmlSecure(xml).documentElement)

    fun linearize(node: Node): String = when (node.nodeType) {
        Node.ELEMENT_NODE -> linearizeElement(node as Element)
        Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> node.nodeValue.orEmpty()
        else -> ""
    }

    fun linearizeChildren(el: Element): String = linearizeChildrenInternal(el)

    private fun linearizeElement(el: Element): String {
        val name = localNameOf(el)
        if (name.endsWith("Pr")) return ""
        return when (name) {
            "t" -> textOf(el)
            "r" -> linearizeRun(el)
            "sSup" -> {
                val base = linearizeOptionalChild(el, "e")
                val sup = linearizeOptionalChild(el, "sup")
                base + formatScript(sup, upper = true)
            }
            "sSub" -> {
                val base = linearizeOptionalChild(el, "e")
                val sub = linearizeOptionalChild(el, "sub")
                base + formatScript(sub, upper = false)
            }
            "sSubSup" -> {
                val base = linearizeOptionalChild(el, "e")
                val sub = linearizeOptionalChild(el, "sub")
                val sup = linearizeOptionalChild(el, "sup")
                base + formatScript(sub, upper = false) + formatScript(sup, upper = true)
            }
            "sPre" -> {
                val base = linearizeOptionalChild(el, "e")
                val sub = linearizeOptionalChild(el, "sub")
                val sup = linearizeOptionalChild(el, "sup")
                formatScript(sub, upper = false) + formatScript(sup, upper = true) + base
            }
            "f" -> linearizeFraction(el)
            "d" -> linearizeDelimiter(el)
            "rad" -> linearizeRadical(el)
            "nary" -> linearizeNary(el)
            "limLow" -> {
                val base = linearizeOptionalChild(el, "e")
                val lim = linearizeOptionalChild(el, "lim")
                base + formatScript(lim, upper = false)
            }
            "limUpp" -> {
                val base = linearizeOptionalChild(el, "e")
                val lim = linearizeOptionalChild(el, "lim")
                base + formatScript(lim, upper = true)
            }
            "acc" -> linearizeAccent(el)
            "bar" -> linearizeBar(el)
            "m" -> linearizeMatrix(el)
            "eqArr" -> linearizeEquationArray(el)
            "func" -> {
                val fName = linearizeOptionalChild(el, "fName")
                val e = linearizeOptionalChild(el, "e")
                if (fName.isEmpty() && e.isEmpty()) linearizeChildrenInternal(el) else fName + e
            }
            "groupChr" -> linearizeGroupChr(el)
            "box", "borderBox", "phant", "oMath", "oMathPara",
            "e", "num", "den", "sub", "sup", "deg", "lim", "fName" -> linearizeChildrenInternal(el)
            else -> linearizeChildrenInternal(el)
        }
    }

    private fun linearizeRun(el: Element): String {
        val sb = StringBuilder()
        val kids = el.childNodes ?: return ""
        for (i in 0 until kids.length) {
            val k = kids.item(i) ?: continue
            if (k.nodeType != Node.ELEMENT_NODE) continue
            val child = k as Element
            val cn = localNameOf(child)
            when {
                cn == "t" -> sb.append(textOf(child))
                cn.endsWith("Pr") -> Unit
                else -> sb.append(linearizeElement(child))
            }
        }
        return sb.toString()
    }

    private fun textOf(el: Element): String {
        val kids = el.childNodes
        if (kids == null || kids.length == 0) return runCatching { el.textContent }.getOrNull().orEmpty()
        val sb = StringBuilder()
        for (i in 0 until kids.length) {
            val k = kids.item(i) ?: continue
            when (k.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(k.nodeValue.orEmpty())
                Node.ELEMENT_NODE -> sb.append(textOf(k as Element))
            }
        }
        if (sb.isEmpty()) {
            val tc = runCatching { el.textContent }.getOrNull()
            if (!tc.isNullOrEmpty() && tc.isNotBlank()) return tc
        }
        return sb.toString()
    }

    private fun linearizeChildrenInternal(el: Element): String {
        val kids = el.childNodes ?: return ""
        val sb = StringBuilder()
        var elementCount = 0
        val directText = StringBuilder()
        for (i in 0 until kids.length) {
            val k = kids.item(i) ?: continue
            when (k.nodeType) {
                Node.ELEMENT_NODE -> {
                    elementCount++
                    val c = k as Element
                    val cn = localNameOf(c)
                    if (cn.endsWith("Pr")) continue
                    if (cn == "t") sb.append(textOf(c)) else sb.append(linearizeElement(c))
                }
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> directText.append(k.nodeValue.orEmpty())
            }
        }
        if (elementCount == 0 && directText.isNotBlank()) return directText.toString()
        return sb.toString()
    }

    private fun directChildren(el: Element): List<Element> {
        val kids = el.childNodes ?: return emptyList()
        val out = ArrayList<Element>(kids.length)
        for (i in 0 until kids.length) {
            val k = kids.item(i) ?: continue
            if (k.nodeType == Node.ELEMENT_NODE) out.add(k as Element)
        }
        return out
    }

    private fun firstChild(el: Element, name: String): Element? {
        val kids = el.childNodes ?: return null
        for (i in 0 until kids.length) {
            val k = kids.item(i) ?: continue
            if (k.nodeType != Node.ELEMENT_NODE) continue
            val child = k as Element
            if (localNameOf(child) == name) return child
        }
        return null
    }

    private fun linearizeOptionalChild(el: Element, name: String): String {
        val c = firstChild(el, name) ?: return ""
        return linearizeElement(c)
    }

    private fun isOn(el: Element?): Boolean {
        if (el == null) return false
        val raw = attrByLocalName(el, "val")
        if (raw == null) return true
        val v = raw.trim().lowercase()
        if (v.isEmpty()) return true
        return v == "on" || v == "1" || v == "true"
    }

    private fun linearizeFraction(el: Element): String {
        val num = linearizeOptionalChild(el, "num")
        val den = linearizeOptionalChild(el, "den")
        if (num.isEmpty() && den.isEmpty()) return linearizeChildrenInternal(el)
        val n = wrapFractionPart(num)
        val d = wrapFractionPart(den)
        return "$n/$d"
    }

    private fun wrapFractionPart(s: String): String {
        if (s.isEmpty()) return ""
        if (isSimpleFractionToken(s) || isOuterWrapped(s)) return s
        return "($s)"
    }

    private fun isSimpleFractionToken(s: String): Boolean {
        if (s.isEmpty()) return false
        for (ch in s) {
            if (ch.isWhitespace()) return false
            if (ch.isLetterOrDigit()) continue
            if (ch == '.') continue
            if (ch in '\u2070'..'\u209F' || ch in '\u1D00'..'\u1DBF' ||
                ch in '\u02B0'..'\u02FF' || ch in '\u0300'..'\u036F' ||
                ch == '\u00B2' || ch == '\u00B3' || ch == '\u00B9'
            ) continue
            return false
        }
        return true
    }

    private fun isOuterWrapped(s: String): Boolean {
        if (s.length < 2) return false
        val open = s.first()
        val close = s.last()
        if (!((open == '(' && close == ')') || (open == '[' && close == ']') || (open == '{' && close == '}'))) return false
        var depth = 0
        for (i in s.indices) {
            val c = s[i]
            if (c == open) depth++
            else if (c == close) {
                depth--
                if (depth == 0 && i != s.length - 1) return false
                if (depth < 0) return false
            }
        }
        return depth == 0
    }

    private fun linearizeDelimiter(el: Element): String {
        val pr = firstChild(el, "dPr")
        val begEl = pr?.let { firstChild(it, "begChr") }
        val endEl = pr?.let { firstChild(it, "endChr") }
        val sepEl = pr?.let { firstChild(it, "sepChr") }
        val beg = if (begEl == null) "(" else (attrByLocalName(begEl, "val") ?: "")
        val end = if (endEl == null) ")" else (attrByLocalName(endEl, "val") ?: "")
        val sep = if (sepEl == null) "|" else (attrByLocalName(sepEl, "val") ?: "|")
        val parts = directChildren(el)
            .filter { localNameOf(it) == "e" }
            .map { linearizeElement(it) }
        val content = if (parts.isEmpty()) linearizeChildrenInternal(el) else parts.joinToString(sep)
        return beg + content + end
    }

    private fun linearizeRadical(el: Element): String {
        val pr = firstChild(el, "radPr")
        val degHide = isOn(pr?.let { firstChild(it, "degHide") })
        val deg = linearizeOptionalChild(el, "deg")
        val base = linearizeOptionalChild(el, "e")
        return if (degHide || deg.isBlank()) "√($base)" else "√[$deg]($base)"
    }

    private fun linearizeNary(el: Element): String {
        val pr = firstChild(el, "naryPr")
        val op = pr?.let { firstChild(it, "chr") }?.let { attrByLocalName(it, "val") }
            ?.takeIf { it.isNotEmpty() } ?: "∫"
        val subHide = isOn(pr?.let { firstChild(it, "subHide") })
        val supHide = isOn(pr?.let { firstChild(it, "supHide") })
        val sub = linearizeOptionalChild(el, "sub")
        val sup = linearizeOptionalChild(el, "sup")
        val e = linearizeOptionalChild(el, "e")
        val sb = StringBuilder(op)
        if (!subHide && sub.isNotEmpty()) sb.append(formatScript(sub, upper = false))
        if (!supHide && sup.isNotEmpty()) sb.append(formatScript(sup, upper = true))
        if (e.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(e)
        }
        return sb.toString()
    }

    private fun linearizeAccent(el: Element): String {
        val pr = firstChild(el, "accPr")
        val raw = pr?.let { firstChild(it, "chr") }?.let { attrByLocalName(it, "val") }
            ?.takeIf { it.isNotEmpty() } ?: "\u0302"
        val base = linearizeOptionalChild(el, "e")
        if (base.isEmpty()) return ""
        val combining = accentMap[raw]
        if (combining == null) return base + raw
        val perChar = combining == "\u0305" || combining == "\u20D7"
        return applyCombining(base, combining, perChar)
    }

    private fun linearizeBar(el: Element): String {
        val pr = firstChild(el, "barPr")
        val pos = pr?.let { firstChild(it, "pos") }?.let { attrByLocalName(it, "val") }?.trim()?.lowercase()
        val base = linearizeOptionalChild(el, "e").ifEmpty { linearizeChildrenInternal(el) }
        if (base.isEmpty()) return ""
        val combining = if (pos == "bot") "\u0332" else "\u0305"
        return applyCombining(base, combining, perChar = true)
    }

    private fun applyCombining(base: String, combining: String, perChar: Boolean): String {
        if (base.isEmpty()) return ""
        if (!perChar) return base + combining
        val sb = StringBuilder(base.length * 2)
        for (ch in base) {
            sb.append(ch)
            if (!ch.isWhitespace() && !isCombiningMark(ch)) sb.append(combining)
        }
        return sb.toString()
    }

    private fun isCombiningMark(ch: Char): Boolean {
        val type = Character.getType(ch)
        return type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt() || ch in '\u0300'..'\u036F' || ch == '\u20D7'
    }

    private fun linearizeMatrix(el: Element): String {
        val rows = directChildren(el).filter { localNameOf(it) == "mr" }.map { row ->
            directChildren(row).filter { localNameOf(it) == "e" }
                .joinToString(", ") { linearizeElement(it) }
        }
        if (rows.isEmpty()) return "[" + linearizeChildrenInternal(el) + "]"
        return "[" + rows.joinToString("; ") + "]"
    }

    private fun linearizeEquationArray(el: Element): String {
        val rows = directChildren(el).filter { localNameOf(it) == "e" }.map { linearizeElement(it) }
        if (rows.isEmpty()) return linearizeChildrenInternal(el)
        return rows.joinToString("; ")
    }

    private fun linearizeGroupChr(el: Element): String {
        val pr = firstChild(el, "groupChrPr")
        val chr = pr?.let { firstChild(it, "chr") }?.let { attrByLocalName(it, "val") }.orEmpty()
        val pos = pr?.let { firstChild(it, "pos") }?.let { attrByLocalName(it, "val") }?.trim()?.lowercase() ?: "bot"
        val base = linearizeOptionalChild(el, "e").ifEmpty { linearizeChildrenInternal(el) }
        if (chr.isEmpty()) return base
        return if (pos == "top") chr + base else base + chr
    }

    private fun formatScript(text: String, upper: Boolean): String {
        if (text.isEmpty()) return ""
        val map = if (upper) superscriptMap else subscriptMap
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val mapped = map[ch] ?: return if (upper) "^{$text}" else "_{$text}"
            sb.append(mapped)
        }
        return sb.toString()
    }

    private val superscriptMap: Map<Char, String> = buildMap {
        put('0', "⁰"); put('1', "¹"); put('2', "²"); put('3', "³"); put('4', "⁴")
        put('5', "⁵"); put('6', "⁶"); put('7', "⁷"); put('8', "⁸"); put('9', "⁹")
        put('+', "⁺"); put('-', "⁻"); put('=', "⁼"); put('(', "⁽"); put(')', "⁾")
        put('a', "ᵃ"); put('b', "ᵇ"); put('c', "ᶜ"); put('d', "ᵈ"); put('e', "ᵉ")
        put('f', "ᶠ"); put('g', "ᵍ"); put('h', "ʰ"); put('i', "ⁱ"); put('j', "ʲ")
        put('k', "ᵏ"); put('l', "ˡ"); put('m', "ᵐ"); put('n', "ⁿ"); put('o', "ᵒ")
        put('p', "ᵖ"); put('r', "ʳ"); put('s', "ˢ"); put('t', "ᵗ"); put('u', "ᵘ")
        put('v', "ᵛ"); put('w', "ʷ"); put('x', "ˣ"); put('y', "ʸ"); put('z', "ᶻ")
        put('A', "ᴬ"); put('B', "ᴮ"); put('D', "ᴰ"); put('E', "ᴱ"); put('G', "ᴳ")
        put('H', "ᴴ"); put('I', "ᴵ"); put('J', "ᴶ"); put('K', "ᴷ"); put('L', "ᴸ")
        put('M', "ᴹ"); put('N', "ᴺ"); put('O', "ᴼ"); put('P', "ᴾ"); put('R', "ᴿ")
        put('T', "ᵀ"); put('U', "ᵁ"); put('V', "ⱽ"); put('W', "ᵂ")
        put('α', "ᵅ"); put('β', "ᵝ"); put('γ', "ᵞ"); put('δ', "ᵟ"); put('ε', "ᵋ")
        put('θ', "ᶿ"); put('ι', "ᶥ"); put('φ', "ᵠ"); put('χ', "ᵡ")
    }

    private val subscriptMap: Map<Char, String> = buildMap {
        put('0', "₀"); put('1', "₁"); put('2', "₂"); put('3', "₃"); put('4', "₄")
        put('5', "₅"); put('6', "₆"); put('7', "₇"); put('8', "₈"); put('9', "₉")
        put('+', "₊"); put('-', "₋"); put('=', "₌"); put('(', "₍"); put(')', "₎")
        put('a', "ₐ"); put('e', "ₑ"); put('h', "ₕ"); put('i', "ᵢ"); put('j', "ⱼ")
        put('k', "ₖ"); put('l', "ₗ"); put('m', "ₘ"); put('n', "ₙ"); put('o', "ₒ")
        put('p', "ₚ"); put('r', "ᵣ"); put('s', "ₛ"); put('t', "ₜ"); put('u', "ᵤ")
        put('v', "ᵥ"); put('x', "ₓ"); put('ə', "ₔ")
        put('β', "ᵦ"); put('γ', "ᵧ"); put('ρ', "ᵨ"); put('φ', "ᵩ"); put('χ', "ᵪ")
    }

    private val accentMap: Map<String, String> = mapOf(
        "\u203E" to "\u0305", "\u00AF" to "\u0305", "\u2014" to "\u0305", "\u0305" to "\u0305",
        "^" to "\u0302", "\u02C6" to "\u0302", "\u0302" to "\u0302",
        "~" to "\u0303", "\u02DC" to "\u0303", "\u0303" to "\u0303",
        "\u2192" to "\u20D7", "\u20D7" to "\u20D7", "\u20D6" to "\u20D7",
        "\u02D9" to "\u0307", "\u0307" to "\u0307",
        "\u00A8" to "\u0308", "\u0308" to "\u0308",
        "\u00B4" to "\u0301", "\u0301" to "\u0301",
        "`" to "\u0300", "\u0300" to "\u0300",
        "\u02D8" to "\u0306", "\u0306" to "\u0306",
    )
}
