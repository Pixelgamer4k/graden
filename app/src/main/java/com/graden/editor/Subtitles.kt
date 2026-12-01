package com.graden.editor

/** Subtitle files in and out: SubRip (.srt), WebVTT (.vtt) and the dialogue of SubStation (.ass, .ssa). Times in µs. */
object Subtitles {
    class Line(val startUs: Long, val endUs: Long, val text: String)

    fun parse(raw: String): List<Line> {
        val text = raw.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
        return if (text.lineSequence().any { it.startsWith("Dialogue:") }) parseAss(text) else parseSrtVtt(text)
    }

    private val TIME = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""")

    private fun time(s: String): Long? {
        val m = TIME.find(s.trim()) ?: return null
        val h = m.groupValues[1].ifEmpty { "0" }.toLong()
        val frac = m.groupValues[4].padEnd(3, '0').take(3).toLong()
        return ((h * 3600 + m.groupValues[2].toLong() * 60 + m.groupValues[3].toLong()) * 1000 + frac) * 1000
    }

    private fun clean(t: String) = t.replace(Regex("<[^>]+>"), "").replace(Regex("""\{[^}]*\}"""), "").replace("\\N", "\n").replace("\\n", "\n").trim()

    private fun parseSrtVtt(text: String): List<Line> {
        val out = ArrayList<Line>()
        for (block in text.split(Regex("\n\\s*\n"))) {
            val lines = block.trim().lines()
            val i = lines.indexOfFirst { "-->" in it }
            if (i < 0) continue
            val (a, b) = lines[i].split("-->").let { it[0] to it.getOrElse(1) { "" } }
            val s = time(a) ?: continue
            val e = time(b.trim().substringBefore(' ')) ?: continue
            val body = clean(lines.drop(i + 1).joinToString("\n"))
            if (body.isNotEmpty() && e > s) out += Line(s, e, body)
        }
        return out.sortedBy { it.startUs }
    }

    private fun parseAss(text: String): List<Line> {
        var fields = listOf("Layer", "Start", "End", "Style", "Name", "MarginL", "MarginR", "MarginV", "Effect", "Text")
        val out = ArrayList<Line>()
        for (l in text.lineSequence()) {
            if (l.startsWith("Format:") && out.isEmpty()) fields = l.removePrefix("Format:").split(',').map { it.trim() }
            if (!l.startsWith("Dialogue:")) continue
            val parts = l.removePrefix("Dialogue:").split(',', limit = fields.size)
            val s = time(parts.getOrNull(fields.indexOf("Start")) ?: continue) ?: continue
            val e = time(parts.getOrNull(fields.indexOf("End")) ?: continue) ?: continue
            val body = clean(parts.getOrNull(fields.indexOf("Text")) ?: continue)
            if (body.isNotEmpty() && e > s) out += Line(s, e, body)
        }
        return out.sortedBy { it.startUs }
    }

    private fun stamp(us: Long): String {
        val ms = us / 1000
        return "%02d:%02d:%02d,%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    }

    /** The texts on the timeline as SubRip, in time order. */
    fun srt(tracks: List<Track>, hidden: Set<Int>): String {
        val all = tracks.filter { it.captions && it.id !in hidden }.flatMap { it.clips }.filter { it.caption?.text?.isNotBlank() == true }.sortedBy { it.startUs }
        return buildString {
            all.forEachIndexed { i, c ->
                append(i + 1).append('\n').append(stamp(c.startUs)).append(" --> ").append(stamp(c.endUs)).append('\n')
                append(c.caption!!.text.trim()).append("\n\n")
            }
        }
    }
}
