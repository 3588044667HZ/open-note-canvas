package data

import org.w3c.dom.Element

data class DocxListLevel(
    val numFmt: String = "decimal",
    val lvlText: String = "%1.",
    val start: Int = 1,
    val indentTwips: Int = 0,
)

/**
 * Numbering definitions parsed from word/numbering.xml (numId -> abstractNum -> lvl,
 * including lvlOverride/startOverride). Pure data; can be constructed in tests via [parseXml].
 */
class DocxNumbering private constructor(
    private val levelsByNum: Map<String, Map<Int, DocxListLevel>>,
) {
    fun level(numId: String, ilvl: Int): DocxListLevel? = levelsByNum[numId]?.get(ilvl)

    fun hasNum(numId: String): Boolean = levelsByNum.containsKey(numId)

    fun numIds(): Set<String> = levelsByNum.keys

    private data class RawLevel(
        val numFmt: String? = null,
        val lvlText: String? = null,
        val start: Int? = null,
        val indentTwips: Int? = null,
    )

    private data class RawOverride(
        val startOverride: Int? = null,
        val level: RawLevel? = null,
    )

    companion object {
        fun parseXml(xml: String): DocxNumbering? {
            if (xml.isBlank()) return null
            val doc = runCatching { parseXmlSecure(xml) }.getOrNull() ?: return null
            val root = doc.documentElement ?: return null
            val abstracts = HashMap<String, MutableMap<Int, RawLevel>>()
            val numsRaw = linkedMapOf<String, Pair<String, MutableMap<Int, RawOverride>>>()

            for (el in childElements(root)) {
                when (localNameOf(el)) {
                    "abstractNum" -> {
                        val absId = attrByLocalName(el, "abstractNumId")?.trim() ?: continue
                        val levels = HashMap<Int, RawLevel>()
                        var fallbackIlvl = 0
                        for (lvlEl in childElements(el)) {
                            if (localNameOf(lvlEl) != "lvl") continue
                            val ilvl = attrByLocalName(lvlEl, "ilvl")?.toIntOrNull() ?: fallbackIlvl
                            fallbackIlvl = ilvl + 1
                            levels[ilvl] = parseLevel(lvlEl)
                        }
                        abstracts[absId] = levels
                    }
                    "num" -> {
                        val numId = attrByLocalName(el, "numId")?.trim() ?: continue
                        val absId = childElements(el).firstOrNull { localNameOf(it) == "abstractNumId" }
                            ?.let { attrByLocalName(it, "val")?.trim() } ?: continue
                        val overrides = mutableMapOf<Int, RawOverride>()
                        for (ovEl in childElements(el)) {
                            if (localNameOf(ovEl) != "lvlOverride") continue
                            val ilvl = attrByLocalName(ovEl, "ilvl")?.toIntOrNull() ?: 0
                            var startOverride: Int? = null
                            var overrideLvl: RawLevel? = null
                            for (c in childElements(ovEl)) {
                                when (localNameOf(c)) {
                                    "startOverride" -> startOverride = attrByLocalName(c, "val")?.toIntOrNull()
                                    "lvl" -> overrideLvl = parseLevel(c)
                                }
                            }
                            overrides[ilvl] = RawOverride(startOverride, overrideLvl)
                        }
                        numsRaw[numId] = absId to overrides
                    }
                }
            }

            val levelsByNum = HashMap<String, Map<Int, DocxListLevel>>()
            for ((numId, pair) in numsRaw) {
                val (absId, overrides) = pair
                val baseLevels = abstracts[absId].orEmpty()
                val ilvls = LinkedHashSet<Int>()
                ilvls.addAll(baseLevels.keys.sorted())
                ilvls.addAll(overrides.keys.sorted())
                val resolved = LinkedHashMap<Int, DocxListLevel>()
                for (ilvl in ilvls) {
                    val base = baseLevels[ilvl] ?: RawLevel()
                    val ov = overrides[ilvl]
                    val ovLvl = ov?.level
                    val fmt = (ovLvl?.numFmt ?: base.numFmt ?: "decimal").trim().lowercase()
                    val text = ovLvl?.lvlText ?: base.lvlText ?: "%${ilvl + 1}."
                    val start = ov?.startOverride ?: ovLvl?.start ?: base.start ?: 1
                    val indent = ovLvl?.indentTwips ?: base.indentTwips ?: 0
                    resolved[ilvl] = DocxListLevel(
                        numFmt = fmt.ifEmpty { "decimal" },
                        lvlText = text,
                        start = start,
                        indentTwips = indent.coerceAtLeast(0),
                    )
                }
                if (resolved.isNotEmpty()) levelsByNum[numId] = resolved
            }
            return DocxNumbering(levelsByNum)
        }

        private fun parseLevel(el: Element): RawLevel {
            var numFmt: String? = null
            var lvlText: String? = null
            var start: Int? = null
            var indent: Int? = null
            for (c in childElements(el)) {
                when (localNameOf(c)) {
                    "numFmt" -> numFmt = attrByLocalName(c, "val")
                    "lvlText" -> lvlText = attrByLocalName(c, "val")
                    "start" -> start = attrByLocalName(c, "val")?.toIntOrNull()
                    "pPr" -> {
                        val ind = childElements(c).firstOrNull { localNameOf(it) == "ind" }
                        if (ind != null) {
                            val left = attrByLocalName(ind, "left")?.toIntOrNull()
                                ?: attrByLocalName(ind, "start")?.toIntOrNull()
                            val hanging = attrByLocalName(ind, "hanging")?.toIntOrNull() ?: 0
                            indent = if (left != null) (left - hanging).coerceAtLeast(0) else null
                        }
                    }
                }
            }
            return RawLevel(numFmt, lvlText, start, indent)
        }

        private fun childElements(el: Element): List<Element> {
            val kids = el.childNodes ?: return emptyList()
            val out = ArrayList<Element>(kids.length)
            for (i in 0 until kids.length) {
                val k = kids.item(i) ?: continue
                if (k.nodeType == org.w3c.dom.Node.ELEMENT_NODE) out.add(k as Element)
            }
            return out
        }
    }
}

/**
 * Stateful list counter + label renderer. Counters are kept per numId (or style fallback key),
 * level increments the current counter, resets deeper levels, honours start/startOverride and
 * renders lvlText placeholders (%1..%9) with the referenced level's number format.
 */
class DocxListNumberer(private val numbering: DocxNumbering? = null) {
    private class ListState {
        val counters = IntArray(9) { -1 }

        fun advance(ilvl: Int, start: Int): Int {
            val cur = counters[ilvl]
            counters[ilvl] = if (cur < 0) start else cur + 1
            for (i in ilvl + 1 until 9) counters[i] = -1
            return counters[ilvl]
        }

        fun resetDeeper(ilvl: Int) {
            for (i in ilvl + 1 until 9) counters[i] = -1
        }
    }

    private val states = HashMap<String, ListState>()

    fun reset() {
        states.clear()
    }

    fun indentTwips(numId: String?, ilvlRaw: Int): Int {
        val id = numId?.trim().orEmpty()
        if (id.isEmpty() || !isActiveNumId(id)) return 0
        val ilvl = ilvlRaw.coerceIn(0, 8)
        return numbering?.level(id, ilvl)?.indentTwips ?: 0
    }

    fun prefixFor(
        numIdRaw: String?,
        ilvlRaw: Int,
        fallbackNumFmt: String? = null,
        styleKey: String? = null,
    ): String? {
        val ilvl = ilvlRaw.coerceIn(0, 8)
        val styleLower = styleKey.orEmpty().lowercase()
        val isListStyle = styleLower.contains("listbullet") || styleLower.contains("listnumber") ||
            styleLower.contains("listparagraph") || styleLower.contains("列表")
        val numId = numIdRaw?.trim()?.takeIf { it.isNotEmpty() }
        val hasNum = numId != null && isActiveNumId(numId)
        if (!hasNum && !isListStyle) return null
        val key = if (hasNum) "num:$numId" else "style:$styleLower"
        val state = states.getOrPut(key) { ListState() }

        val def = if (hasNum) numbering?.level(numId!!, ilvl) else null
        if (def != null) {
            val fmt = def.numFmt.lowercase()
            if (fmt == "bullet") {
                state.resetDeeper(ilvl)
                return bulletLabel(def.lvlText, ilvl) + " "
            }
            val value = state.advance(ilvl, def.start)
            if (fmt == "none") return null
            val template = def.lvlText.ifEmpty { "%${ilvl + 1}." }
            val rendered = renderTemplate(template, numId!!, ilvl, state, value).trimEnd()
            val prefix = rendered.ifEmpty { "$value." }
            return "$prefix "
        }

        val fmtLower = fallbackNumFmt?.trim()?.lowercase().orEmpty()
        val ordered = when {
            fmtLower.isNotEmpty() && fmtLower != "bullet" && fmtLower != "none" -> true
            fmtLower == "bullet" -> false
            styleLower.contains("number") || styleLower.contains("decimal") -> true
            else -> false
        }
        if (!ordered) return "• "
        val value = state.advance(ilvl, 1)
        val fmt = if (fmtLower.isEmpty() || fmtLower == "bullet" || fmtLower == "none") "decimal" else fmtLower
        return formatNumber(value, fmt) + ". "
    }

    private fun isActiveNumId(numId: String): Boolean {
        val n = numId.toIntOrNull()
        return n == null || n != 0
    }

    private fun renderTemplate(template: String, numId: String, ilvl: Int, state: ListState, currentValue: Int): String {
        val sb = StringBuilder(template.length + 8)
        var i = 0
        while (i < template.length) {
            val ch = template[i]
            if (ch == '%' && i + 1 < template.length && template[i + 1] in '1'..'9') {
                val ref = template[i + 1] - '1'
                val refDef = numbering?.level(numId, ref)
                if (refDef != null) {
                    val fmt = refDef.numFmt.lowercase()
                    when {
                        fmt == "bullet" -> sb.append(bulletLabel(refDef.lvlText, ref))
                        fmt == "none" -> Unit
                        else -> {
                            val v = if (ref == ilvl) currentValue
                            else state.counters[ref].takeIf { it >= 0 } ?: refDef.start
                            sb.append(formatNumber(v, fmt))
                        }
                    }
                } else if (ref == ilvl) {
                    sb.append(currentValue)
                } else {
                    sb.append('1')
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    companion object {
        fun formatNumber(value: Int, numFmt: String): String {
            val fmt = numFmt.trim().lowercase().replace("_", "").replace("-", "")
            return when (fmt) {
                "decimal" -> value.toString()
                "decimalzero" -> if (value in 0..9) value.toString().padStart(2, '0') else value.toString()
                "lowerletter" -> toLetters(value).lowercase()
                "upperletter" -> toLetters(value).uppercase()
                "lowerroman" -> toRoman(value).lowercase()
                "upperroman" -> toRoman(value)
                "chinesecounting", "chinesecountingthousand", "chineselegal", "chinesecountingtenhousand" -> chineseCounting(value)
                "none" -> ""
                else -> value.toString()
            }
        }

        private fun toLetters(value: Int): String {
            if (value <= 0) return value.toString()
            var n = value
            val sb = StringBuilder()
            while (n > 0) {
                n--
                sb.append(('a' + (n % 26)))
                n /= 26
            }
            return sb.reverse().toString()
        }

        private fun toRoman(value: Int): String {
            if (value <= 0) return value.toString()
            if (value > 3999) return value.toString()
            val table = listOf(
                1000 to "M", 900 to "CM", 500 to "D", 400 to "CD",
                100 to "C", 90 to "XC", 50 to "L", 40 to "XL",
                10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I",
            )
            var n = value
            val sb = StringBuilder()
            for ((v, s) in table) {
                while (n >= v) {
                    sb.append(s)
                    n -= v
                }
            }
            return sb.toString()
        }

        private fun chineseCounting(value: Int): String {
            if (value <= 0 || value >= 100) return value.toString()
            val digits = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")
            if (value < 10) return digits[value]
            val tens = value / 10
            val ones = value % 10
            val sb = StringBuilder()
            if (tens > 1) sb.append(digits[tens])
            sb.append('十')
            if (ones > 0) sb.append(digits[ones])
            return sb.toString()
        }

        private fun bulletLabel(raw: String, ilvl: Int): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return defaultBullet(ilvl)
            val mapped = buildString {
                for (ch in trimmed) {
                    append(
                        when (ch) {
                            '\uF0B7' -> '•'
                            '\uF0A7' -> '▪'
                            '\uF0D8' -> '➢'
                            '\uF0FC' -> '✓'
                            '\uF076' -> '•'
                            '\uF06C' -> '●'
                            '\uF0A8' -> '◦'
                            '\uF06E' -> '▪'
                            '\uF0B0' -> '▪'
                            'o' -> '◦'
                            'O' -> '○'
                            else -> ch
                        },
                    )
                }
            }
            return mapped.ifBlank { defaultBullet(ilvl) }
        }

        private fun defaultBullet(ilvl: Int): String = when (ilvl % 4) {
            0 -> "•"
            1 -> "◦"
            2 -> "▪"
            else -> "•"
        }
    }
}
