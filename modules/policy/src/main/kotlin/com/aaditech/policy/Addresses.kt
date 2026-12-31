package com.aaditech.policy

import java.net.InetAddress
import java.net.UnknownHostException

public enum class IpFamily { IPV4, IPV6 }

/** An IP literal. Parsing never performs a DNS lookup. IPv4-mapped IPv6 collapses to IPv4. */
public class IpAddress private constructor(private val bytes: ByteArray) {
    public val family: IpFamily = if (bytes.size == 4) IpFamily.IPV4 else IpFamily.IPV6
    internal val bitLength: Int get() = bytes.size * 8

    internal fun sharesPrefix(other: IpAddress, bits: Int): Boolean {
        if (bytes.size != other.bytes.size) return false
        for (i in 0 until bits) {
            val mask = 0x80 ushr (i % 8)
            if ((bytes[i / 8].toInt() xor other.bytes[i / 8].toInt()) and mask != 0) return false
        }
        return true
    }

    /** The IPv4 host behind a well-known NAT64 address (64:ff9b::/96), otherwise null. */
    public fun wellKnownNat64Target(): IpAddress? =
        if (family == IpFamily.IPV6 && NAT64_PREFIX.indices.all { bytes[it] == NAT64_PREFIX[it] }) {
            IpAddress(bytes.copyOfRange(NAT64_PREFIX.size, bytes.size))
        } else {
            null
        }

    override fun equals(other: Any?): Boolean = other is IpAddress && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = InetAddress.getByAddress(bytes).hostAddress

    public companion object {
        private val IPV4 = Regex("""(0|[1-9]\d{0,2})(\.(0|[1-9]\d{0,2})){3}""")
        private val NAT64_PREFIX = byteArrayOf(0, 0x64, 0xff.toByte(), 0x9b.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        private val IPV6_CHARS = Regex("""[0-9A-Fa-f:.]+""")

        public fun parse(literal: String): IpAddress? {
            if (IPV4.matches(literal)) {
                val octets = literal.split('.').map(String::toInt)
                if (octets.any { it > 255 }) return null
                return IpAddress(ByteArray(4) { octets[it].toByte() })
            }
            // Requiring a colon guarantees InetAddress treats the input as a literal, not a host.
            if (':' !in literal || !IPV6_CHARS.matches(literal)) return null
            return try {
                IpAddress(InetAddress.getByName(literal).address)
            } catch (_: UnknownHostException) {
                null
            }
        }
    }
}

public class Cidr private constructor(
    public val base: IpAddress,
    public val prefix: Int,
) {
    public fun contains(address: IpAddress): Boolean = base.sharesPrefix(address, prefix)

    public fun contains(other: Cidr): Boolean =
        prefix <= other.prefix && base.sharesPrefix(other.base, prefix)

    override fun toString(): String = "$base/$prefix"

    public companion object {
        public fun parse(text: String): Cidr {
            val parts = text.split('/')
            require(parts.size == 2) { "CIDR needs an explicit prefix: $text" }
            val base = requireNotNull(IpAddress.parse(parts[0])) { "Bad address in CIDR: $text" }
            // The prefix would silently change meaning once the base collapses to IPv4.
            require(':' !in parts[0] || base.family == IpFamily.IPV6) { "Use an IPv4 CIDR: $text" }
            val prefix = requireNotNull(parts[1].toIntOrNull()) { "Bad prefix in CIDR: $text" }
            require(prefix in 0..base.bitLength) { "Prefix out of range: $text" }
            return Cidr(base, prefix)
        }
    }
}

/**
 * Ranges treated as local network. Carrier-grade NAT (100.64.0.0/10) is excluded because it is the
 * carrier's network. Loopback and the unspecified address are excluded because they stay on the device.
 */
public object LocalNetwork {
    private val RANGES = listOf(
        "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16",
        "224.0.0.0/4", "255.255.255.255/32", "fc00::/7", "fe80::/10", "fec0::/10", "ff00::/8",
    ).map(Cidr::parse)

    public fun contains(address: IpAddress): Boolean = RANGES.any { it.contains(address) }
}
