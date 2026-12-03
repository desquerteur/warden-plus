package com.warden.blocker.hosts

/**
 * Turns hosts files, plain domain lists and Adblock-style rules into clean domain names.
 * The format is recognised per line, so mixed files and every common list work without a
 * format choice:
 *  - hosts: `0.0.0.0 ads.example.com tracker.example.com  # comment` (any IPv4/IPv6 sink address)
 *  - plain domains: `ads.example.com`, also wildcard style `*.ads.example.com` (OISD, hagezi)
 *  - Adblock / AdGuard DNS: `||ads.example.com^`, `||*.ads.example.com^`, `ads.example.com^`;
 *    `$important` / `$all` / `$document` allowed, rules with other modifiers, paths, cosmetic
 *    rules (`##`) and exceptions (`@@`) are skipped.
 *
 * A wildcard `*.example.com` becomes `example.com`: the filter blocks a domain with all its
 * subdomains anyway. Loopback names, bare IPs, single-label names, inner wildcards and anything
 * that isn't a valid DNS name are dropped. Pure Kotlin so it can be unit-tested without Android.
 */
object HostsParser {

    private val IGNORED = setOf(
        "localhost", "localhost.localdomain", "local", "broadcasthost", "0.0.0.0",
        "ip6-localhost", "ip6-loopback", "ip6-localnet", "ip6-mcastprefix",
        "ip6-allnodes", "ip6-allrouters", "ip6-allhosts",
    )

    /** Element hiding / scriptlet rules: page cosmetics, nothing DNS can block. */
    private val COSMETIC_MARKERS = listOf("##", "#@#", "#?#", "#$#", "#%#")

    /** Adblock modifiers that still mean "block the whole domain"; any other one is skipped. */
    private val DNS_MODIFIERS = setOf("important", "all", "document", "doc")

    /** Parse a whole list; result is lowercase, de-duplicated, in first-seen order. */
    fun parse(lines: Sequence<String>): Set<String> {
        val out = LinkedHashSet<String>()
        lines.forEach { line -> parseLine(line) { out += it } }
        return out
    }

    /** Emit every valid domain found on [line] to [emit] (may be called several times). */
    fun parseLine(line: String, emit: (String) -> Unit) {
        var text = line.removePrefix("\uFEFF").trim()
        if (text.isEmpty() || text[0] == '!' || text[0] == '[' || text.startsWith("@@")) return
        // Cosmetic rules (`example.com##.ad`) hide page elements; cutting at '#' would block the site.
        if (COSMETIC_MARKERS.any { it in text }) return
        text = text.substringBefore('#').trim()
        if (text.isEmpty()) return

        if (text.startsWith("||")) {
            adblockDomain(text.substring(2))?.let(emit)
            return
        }

        val tokens = tokenize(text)
        when {
            isIpAddress(tokens[0]) -> for (i in 1 until tokens.size) normalize(tokens[i])?.let(emit)
            tokens.size == 1 && '^' in text -> adblockDomain(text)?.let(emit) // AdGuard DNS `example.com^`
            tokens.size == 1 -> listEntry(tokens[0])?.let(emit)
            // Anything else ("foo bar baz") isn't a format we understand — skip it.
        }
    }

    /** `example.com^` (after `||`) → `example.com`; null for rules DNS can't express. */
    private fun adblockDomain(body: String): String? {
        val end = body.indexOfFirst { it == '^' || it == '/' || it == '$' || it == '|' }
        if (end <= 0) return null
        val rest = body.substring(end)
        val plain = rest == "^" || rest == "^|" ||
            (rest.startsWith("^$") && rest.substring(2).split(',').all { it in DNS_MODIFIERS })
        if (!plain) return null
        return listEntry(body.substring(0, end))
    }

    /** A list entry: a domain, or `*.domain` which the filter covers by blocking the domain. */
    private fun listEntry(token: String): String? = normalize(token.removePrefix("*."))

    /** Lowercase, drop a trailing dot, and validate. */
    fun normalize(token: String): String? {
        val d = token.trim().lowercase().removeSuffix(".")
        if (d in IGNORED || isIpAddress(d) || !isValidDomain(d)) return null
        return d
    }

    /** RFC-1035-ish check: 2+ labels of 1–63 chars from [a-z0-9-_], no leading/trailing hyphen. */
    fun isValidDomain(d: String): Boolean {
        if (d.length !in 3..253) return false
        var labelStart = 0
        var labels = 0
        var lastLabelNumeric = true
        for (i in 0..d.length) {
            if (i == d.length || d[i] == '.') {
                val len = i - labelStart
                if (len !in 1..63) return false
                if (d[labelStart] == '-' || d[i - 1] == '-') return false
                lastLabelNumeric = (labelStart until i).all { d[it] in '0'..'9' }
                labels++
                labelStart = i + 1
            } else {
                val c = d[i]
                val ok = c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_'
                if (!ok) return false
            }
        }
        // A real TLD is never all digits; this also rejects dotted IPv4-like strings.
        return labels >= 2 && !lastLabelNumeric
    }

    /** True for dotted IPv4 (`127.0.0.1`) or anything containing ':' (IPv6, e.g. `::1`). */
    fun isIpAddress(s: String): Boolean {
        if (':' in s) return true
        val parts = s.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it in '0'..'9' } }
    }

    /** Split on runs of whitespace without a Regex — this runs ~100k times per import. */
    private fun tokenize(s: String): List<String> {
        val out = ArrayList<String>(2)
        var i = 0
        while (i < s.length) {
            while (i < s.length && s[i].isWhitespace()) i++
            val start = i
            while (i < s.length && !s[i].isWhitespace()) i++
            if (i > start) out += s.substring(start, i)
        }
        return out
    }
}
