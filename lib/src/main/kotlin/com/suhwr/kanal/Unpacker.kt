package com.suhwr.kanal

/** Decoder for Dean Edwards' `eval(function(p,a,c,k,e,d){...})` packer that many video hosts use. */
object Unpacker {
    private val packed = Regex("""}\s*\(\s*'(.*?)'\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*'(.*?)'\.split\('\|'\)""", RegexOption.DOT_MATCHES_ALL)
    private val word = Regex("""\b\w+\b""")
    private const val DIGITS = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

    private fun encode(n: Int, radix: Int): String =
        (if (n >= radix) encode(n / radix, radix) else "") + DIGITS[n % radix]

    /** Every packed script in [html], unpacked; empty when there is none. */
    fun unpackAll(html: String): List<String> = packed.findAll(html).mapNotNull { m ->
        runCatching {
            val payload = m.groupValues[1].replace("\\'", "'")
            val radix = m.groupValues[2].toInt()
            val count = m.groupValues[3].toInt()
            val words = m.groupValues[4].split('|')
            if (radix > DIGITS.length) return@mapNotNull null
            val table = HashMap<String, String>(count)
            for (i in 0 until count) {
                val key = encode(i, radix)
                table[key] = words.getOrNull(i)?.ifEmpty { null } ?: key
            }
            word.replace(payload) { table[it.value] ?: it.value }
        }.getOrNull()
    }.toList()

    /** [html] followed by its unpacked scripts, so searches see both. */
    fun expand(html: String): String = (listOf(html) + unpackAll(html)).joinToString("\n")
}
