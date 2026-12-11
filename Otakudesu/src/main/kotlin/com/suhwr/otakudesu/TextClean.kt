package com.suhwr.otakudesu

import org.jsoup.nodes.Element

object TextClean {
    private val space = Regex("\\s+")
    private val prefix = Regex("(?i)^(nonton\\s+anime\\s+|nonton\\s+|anime\\s+)")
    private val suffix = Regex("(?i)\\s+(subtitle indonesia|subtitle indo|sub indo|bahasa indonesia|sub indo batch|batch sub indo|\\(batch\\)|batch)$")
    private val epSuffix = Regex("(?i)\\s+(episode\\s+\\(?\\d+\\)?|ep\\s+\\(?\\d+\\)?)$")
    private val branding = Regex("(?i)\\s*(\\||-)\\s*(samehadaku|kuronime|otakudesu|otaku\\s+desu|animasu|sokuja|alqanime|kuramanime).*$")
    private val oldNew = Regex("(?i)\\((terlama|terbaru)\\)")
    private val subDate = Regex("(?i)Sub[A-Za-z]+\\s+\\d+,\\s+\\d+.*$")
    private val subEnd = Regex("(?i)Sub\\s*$")
    private val digits = Regex("^\\d+$")
    private val imgAttrs = listOf("data-src", "data-lazy-src", "data-original", "data-url", "data-srcset", "src")

    fun cleanText(s: String?): String = s?.replace(space, " ")?.trim() ?: ""

    fun cleanTitle(s: String?): String {
        val t = cleanText(s)
        if (t.isEmpty()) return ""
        val out = t.replace(branding, "").replace(prefix, "").replace(suffix, "")
            .replace(epSuffix, "").replace(suffix, "")
        return cleanText(out.trim(' ', '-', ':', '|'))
    }

    fun cleanEpisodeTitle(title: String?, animeTitle: String, epNum: Int?): String {
        var t = cleanText(title)
        if (t.isEmpty()) return if (epNum != null) "Episode $epNum" else ""
        t = t.replace(oldNew, "").replace(suffix, "").replace(subDate, "").replace(subEnd, "")
        if (animeTitle.isNotEmpty()) t = t.replace(animeTitle, "")
        t = cleanText(t.trim(' ', '-', ':', '|'))
        if (digits.matches(t)) t = "Episode $t"
        else if (t.lowercase().startsWith("ep ")) t = "Episode " + t.substring(3).trim()
        if (t.isEmpty() && epNum != null) t = "Episode $epNum"
        return cleanText(t)
    }

    fun labelValue(s: String?): String {
        val t = cleanText(s)
        val i = t.indexOf(':')
        return if (i < 0) t else cleanText(t.substring(i + 1))
    }

    fun extractImgSrc(img: Element?): String? {
        if (img == null) return null
        for (attr in imgAttrs) {
            if (!img.hasAttr(attr)) continue
            var v = img.attr(attr).trim()
            if (v.isEmpty() || v.startsWith("data:image")) continue
            if (attr == "data-srcset") v = v.split(" ").first()
            if (v.startsWith("//")) v = "https:$v"
            return v
        }
        return null
    }
}
