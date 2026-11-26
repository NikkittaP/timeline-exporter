package io.github.nikkittap.timelineexporter.export

/**
 * Escape the five characters that have special meaning in XML attribute or
 * element text, and drop the ones XML 1.0 cannot hold at all: control
 * characters other than tab, LF and CR, U+FFFE/U+FFFF and half a surrogate
 * pair. One of those in a place name or a user's label (pasted text brings
 * them) made the whole GPX or KML file unreadable to Google Earth and most
 * parsers, escaped or not. Short-circuits on the common case where nothing
 * needs it.
 *
 * Shared between GpxExporter and KmlExporter — both emit XML.
 */
internal fun escapeXml(s: String): String {
    if (s.none { it == '&' || it == '<' || it == '>' || it == '"' || it == '\'' || !isPlainXmlChar(it) }) return s
    val sb = StringBuilder(s.length + 16)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                sb.append(c).append(s[i + 1])
                i++
            }
            c == '&' -> sb.append("&amp;")
            c == '<' -> sb.append("&lt;")
            c == '>' -> sb.append("&gt;")
            c == '"' -> sb.append("&quot;")
            c == '\'' -> sb.append("&apos;")
            isPlainXmlChar(c) -> sb.append(c)
            // Anything else is not a character XML allows: left out.
        }
        i++
    }
    return sb.toString()
}

/** A character XML 1.0 takes as it is, outside a surrogate pair. */
private fun isPlainXmlChar(c: Char): Boolean =
    c == '\t' || c == '\n' || c == '\r' ||
        (c >= ' ' && !c.isSurrogate() && c.code != 0xFFFE && c.code != 0xFFFF)
