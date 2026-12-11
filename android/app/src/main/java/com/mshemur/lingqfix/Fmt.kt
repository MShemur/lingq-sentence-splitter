package com.mshemur.lingqfix

import org.json.JSONArray
import org.json.JSONObject

// Bold / italic of a lesson sentence as ranges ("fmt") instead of Markdown stars: port of web/src/reader/fmt.ts, keep in step.
// fmt: [start, end, kind] list, UTF-16 offsets into the sentence text, end exclusive; kind 'b' bold, 'i' italic.
// A sentence with an fmt key (even []) has literal text; without it the legacy star markup is read (Sent.emphSpans).
// Used only when the lesson source is our own server (LingqApi.isServer); LingQ lessons keep the stars.

/** [a, e) of a sentence text with kind [k] ('b' or 'i'). */
data class FmtRange(val a: Int, val e: Int, val k: Char)

/** Plain text + its ranges. */
class FmtText(val plain: String, val fmt: List<FmtRange>)

object Fmt {
    /** Sorted, same-kind ranges merged (touching or overlapping), empty / out-of-text ranges dropped. */
    fun norm(fmt: List<FmtRange>, len: Int = Int.MAX_VALUE): List<FmtRange> {
        val out = mutableListOf<FmtRange>()
        for (kind in charArrayOf('b', 'i')) {
            val rs = fmt.filter { it.k == kind }.map { maxOf(0, it.a) to minOf(len, it.e) }.filter { it.second > it.first }
                .sortedBy { it.first }
            var ca = -1; var ce = -1
            for ((a, e) in rs) {
                if (ca >= 0 && a <= ce) ce = maxOf(ce, e)
                else { if (ca >= 0) out += FmtRange(ca, ce, kind); ca = a; ce = e }
            }
            if (ca >= 0) out += FmtRange(ca, ce, kind)
        }
        return out.sortedWith(compareBy<FmtRange>({ it.a }, { if (it.k == 'b') 0 else 1 }))
    }

    /** Legacy star markup -> plain text + ranges (markers removed, Sent.emphSpans rules). */
    fun fromStars(text: String): FmtText {
        val spans = Sent.emphSpans(text)
        if (spans.isEmpty()) return FmtText(text, emptyList())
        val hide = BooleanArray(text.length)
        for (x in spans) {
            for (k in x.at until x.cs) hide[k] = true
            for (k in x.ce until x.end) hide[k] = true
        }
        val map = IntArray(text.length + 1)      // old offset -> new offset
        val sb = StringBuilder()
        for (k in text.indices) { map[k] = sb.length; if (!hide[k]) sb.append(text[k]) }
        map[text.length] = sb.length
        val fmt = mutableListOf<FmtRange>()
        for (x in spans) {
            val a = map[x.cs]; val e = map[x.ce]
            if (x.mk.length >= 2) fmt += FmtRange(a, e, 'b')
            if (x.mk.length == 1 || x.mk.length == 3) fmt += FmtRange(a, e, 'i')
        }
        return FmtText(sb.toString(), norm(fmt, sb.length))
    }

    /** Plain text + ranges -> text with ** / * / *** (only as interchange with the AI, never stored for server lessons). */
    fun toStars(plain: String, fmt: List<FmtRange>): String {
        if (fmt.isEmpty()) return plain
        val cuts = sortedSetOf(0, plain.length)
        for (r in fmt) { cuts += maxOf(0, r.a); cuts += minOf(plain.length, r.e) }
        val pts = cuts.toList()
        val out = StringBuilder()
        for (q in 0 until pts.size - 1) {
            val a = pts[q]; val e = pts[q + 1]
            val seg = plain.substring(a, e)
            var bits = 0
            for (r in fmt) if (r.a <= a && r.e >= e) bits = bits or (if (r.k == 'b') 1 else 2)
            val mk = when (bits) { 3 -> "***"; 1 -> "**"; 2 -> "*"; else -> "" }
            val core = seg.trim()
            if (mk.isEmpty() || core.isEmpty()) { out.append(seg); continue }
            val lead = seg.length - seg.trimStart().length
            out.append(seg.substring(0, lead)).append(mk).append(core).append(mk).append(seg.substring(lead + core.length))
        }
        return out.toString()
    }

    /** Ranges of a sentence: its fmt, or the converted legacy stars ([fmt] null = legacy). [FmtText.plain] is the text to store. */
    fun sentenceFmt(text: String, fmt: List<FmtRange>?): FmtText =
        if (fmt != null) FmtText(text, norm(fmt, text.length)) else fromStars(text)

    /**
     * Ranges after the text changed from [oldText] to [newText] (common prefix / suffix diff). Ranges after the change
     * shift; ones overlapping it grow / shrink with it; an insertion strictly inside a range extends it, at an edge not.
     */
    fun remap(oldText: String, newText: String, fmt: List<FmtRange>): List<FmtRange> {
        if (oldText == newText) return fmt
        val ol = oldText.length; val nl = newText.length
        var p = 0
        while (p < ol && p < nl && oldText[p] == newText[p]) p++
        var s = 0
        while (s < ol - p && s < nl - p && oldText[ol - 1 - s] == newText[nl - 1 - s]) s++
        val oe = ol - s; val ne = nl - s; val delta = nl - ol
        val out = mutableListOf<FmtRange>()
        for ((a, e, k) in fmt) {
            val na: Int; val ne2: Int
            if (oe == p) {      // pure insertion at p
                na = if (a >= p) a + delta else a
                ne2 = if (e > p) e + delta else e
            } else {
                na = if (a <= p) a else if (a >= oe) a + delta else p
                ne2 = if (e <= p) e else if (e >= oe) e + delta else ne
            }
            if (ne2 > na) out += FmtRange(na, ne2, k)
        }
        return norm(out, nl)
    }

    /** Whole [start, end) already has [kind] -> taken off there, else put on. */
    fun toggle(fmt: List<FmtRange>, start: Int, end: Int, kind: Char): List<FmtRange> {
        if (end <= start) return norm(fmt)
        val all = norm(fmt)
        val of = all.filter { it.k == kind }
        if (of.none { it.a <= start && it.e >= end }) return norm(fmt + FmtRange(start, end, kind))
        val out = all.filter { it.k != kind }.toMutableList()
        for ((a, e) in of) {
            if (e <= start || a >= end) { out += FmtRange(a, e, kind); continue }
            if (a < start) out += FmtRange(a, start, kind)
            if (e > end) out += FmtRange(end, e, kind)
        }
        return norm(out)
    }

    /** Whether every char of [start, end) has [kind]. */
    fun has(fmt: List<FmtRange>, start: Int, end: Int, kind: Char): Boolean =
        norm(fmt).any { it.k == kind && it.a <= start && it.e >= end }

    /** Joins two sentences (b after a, [sepLen] chars between): b's ranges shift by aLen + sepLen. */
    fun concat(aLen: Int, aFmt: List<FmtRange>, sepLen: Int, bFmt: List<FmtRange>): List<FmtRange> {
        val off = aLen + sepLen
        return norm(aFmt + bFmt.map { FmtRange(it.a + off, it.e + off, it.k) })
    }

    // --- JSON ---

    fun toJson(fmt: List<FmtRange>): JSONArray {
        val arr = JSONArray()
        for (r in fmt) arr.put(JSONArray().put(r.a).put(r.e).put(r.k.toString()))
        return arr
    }

    /** The "fmt" of a sentence object: null when the key is absent (legacy sentence), a list (maybe empty) when present. */
    fun fromJson(o: JSONObject, len: Int = Int.MAX_VALUE): List<FmtRange>? {
        val arr = o.optJSONArray("fmt") ?: return null
        val out = mutableListOf<FmtRange>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONArray(i) ?: continue
            val k = r.optString(2)
            if (r.length() >= 3 && (k == "b" || k == "i")) out += FmtRange(r.optInt(0), r.optInt(1), k[0])
        }
        return norm(out, len)
    }

    /** Like [fromJson], but offsets relative to the trimmed text (the reader works with trimmed sentence texts). */
    fun fromJsonTrimmed(o: JSONObject): List<FmtRange>? {
        val raw = o.optString("text")
        val lead = raw.length - raw.trimStart().length
        val len = raw.trim().length
        val f = fromJson(o) ?: return null
        if (lead == 0) return norm(f, len)
        return norm(f.map { FmtRange(it.a - lead, it.e - lead, it.k) }, len)
    }

    /** Text of a sentence object for the AI / plain-text editing: ranges drawn as stars (server) or the stored text (LingQ). */
    fun starText(o: JSONObject, srv: Boolean): String {
        val t = o.optString("text").trim()
        if (!srv) return t
        val f = fromJsonTrimmed(o) ?: return t
        return toStars(t, f)
    }

    /** Stores [plain] + [fmt] in sentence object [o] (text, cleanText, fmt). */
    fun put(o: JSONObject, plain: String, fmt: List<FmtRange>) {
        o.put("text", plain); o.put("cleanText", plain); o.put("fmt", toJson(norm(fmt, plain.length)))
    }

    /** Stores a text with legacy stars in [o] as plain text + ranges. */
    fun putStars(o: JSONObject, stars: String) {
        val f = fromStars(stars)
        put(o, f.plain, f.fmt)
    }
}
