package com.aaditech.policy

import java.net.IDN

/** Canonical form of DNS names: lower-case ASCII (A-labels), no trailing dot. */
public object DomainName {
    private const val MAX_NAME = 253
    private const val MAX_LABEL = 63

    // IDNA2003 (java.net.IDN) and IDNA2008/UTS-46 resolve these to different registrable names.
    // Guessing could block or allow the wrong site, so callers must supply the A-label instead.
    private val DEVIATION_CHARS = setOf('\u00DF', '\u1E9E', '\u03C2', '\u200C', '\u200D')

    /** Returns the canonical name, or null when [raw] is not an unambiguous DNS name. */
    public fun normalize(raw: String): String? {
        if (raw.any { it in DEVIATION_CHARS }) return null
        val ascii = try {
            IDN.toASCII(raw)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val name = ascii.removeSuffix(".").map(::lowerAscii).joinToString("")
        if (name.isEmpty() || name.length > MAX_NAME) return null
        val labels = name.split('.')
        if (labels.any { !isLabel(it) }) return null
        // An all-numeric final label is an IPv4 literal, never a DNS name.
        if (labels.last().all { it in '0'..'9' }) return null
        return name
    }

    // Underscore is legal in DNS owner names such as _dns.resolver.arpa.
    private fun isLabel(label: String): Boolean =
        label.length in 1..MAX_LABEL &&
            label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }

    private fun lowerAscii(c: Char): Char = if (c in 'A'..'Z') c + 32 else c
}

public enum class DomainMatch {
    /** The name itself only. */
    EXACT,

    /** The name and everything below it. */
    SUFFIX,

    /** Everything below the name, excluding the name. */
    SUBDOMAINS,
}

public class DomainPattern private constructor(
    public val match: DomainMatch,
    public val name: String,
) {
    /** [host] must already be canonical. */
    public fun matches(host: String): Boolean = when (match) {
        DomainMatch.EXACT -> host == name
        DomainMatch.SUFFIX -> host == name || isBelow(host)
        DomainMatch.SUBDOMAINS -> isBelow(host)
    }

    /** True when every host matched by [other] is also matched by this pattern. */
    public fun contains(other: DomainPattern): Boolean = when (match) {
        DomainMatch.EXACT -> other.match == DomainMatch.EXACT && other.name == name
        DomainMatch.SUFFIX -> matches(other.name)
        DomainMatch.SUBDOMAINS ->
            isBelow(other.name) || (other.name == name && other.match == DomainMatch.SUBDOMAINS)
    }

    private fun isBelow(host: String): Boolean =
        host.length > name.length && host.endsWith(name) && host[host.length - name.length - 1] == '.'

    override fun equals(other: Any?): Boolean =
        other is DomainPattern && other.match == match && other.name == name

    override fun hashCode(): Int = 31 * match.hashCode() + name.hashCode()

    override fun toString(): String = "$match:$name"

    public companion object {
        public fun of(match: DomainMatch, raw: String): DomainPattern =
            DomainPattern(
                match,
                requireNotNull(DomainName.normalize(raw)) { "Not an unambiguous DNS name: $raw" },
            )
    }
}
