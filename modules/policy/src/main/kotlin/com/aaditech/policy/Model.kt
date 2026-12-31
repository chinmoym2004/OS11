package com.aaditech.policy

public enum class Direction { INBOUND, OUTBOUND }
public enum class Protocol { TCP, UDP, OTHER }
public enum class NetworkInterfaceType { WIFI, CELLULAR, ETHERNET, VPN, LOOPBACK, UNKNOWN }
public enum class ForegroundState { FOREGROUND, BACKGROUND, UNKNOWN }

/** ALLOW and DENY are enforced. ASK denies now and requests one notification. */
public enum class RuleAction { ALLOW, DENY, ASK }
public enum class RuleSource { PLATFORM, USER }

/**
 * How a flow's domain was learned. [mayGrant] is false where the app chooses the name: it could
 * claim an allowed name while connecting anywhere, so such a name can only restrict.
 */
public enum class DomainEvidence(internal val mayGrant: Boolean) {
    /** The app's own lookup, answered by the filtering resolver, returned this address. */
    DNS_CORRELATED(true),

    /** Sent by the app and not checked against the address. */
    TLS_SNI(false),

    /**
     * The flow is a query that the filtering resolver itself answers. Never a packet sent elsewhere,
     * so its remote address is only the resolver's virtual endpoint and address rules skip it.
     */
    DNS_QUERY(true),

    /** Reported by the protected browser engine, never by page content. */
    BROWSER(true),

    /** Several names fit. Never matches a domain rule. */
    AMBIGUOUS(false),
}

public data class PackageIdentity(val packageName: String, val signerSha256: String)

/** The app owning a flow, as resolved by a trusted component, never by the app itself. */
public sealed interface AppIdentity {
    public data object Unknown : AppIdentity

    /** More than one package means a shared UID: the kernel cannot tell its members apart. */
    public data class Known(val uid: Int, val packages: Set<PackageIdentity>) : AppIdentity {
        init {
            require(packages.isNotEmpty()) { "Known identity needs at least one package" }
        }

        val isShared: Boolean get() = packages.size > 1
    }
}

public data class ObservedDomain(val name: String, val evidence: DomainEvidence) {
    init {
        require(DomainName.normalize(name) == name) { "Domain must be canonical: $name" }
    }
}

public data class Flow(
    val userId: Int,
    val app: AppIdentity,
    val direction: Direction,
    val protocol: Protocol,
    val remote: IpAddress,
    val remotePort: Int?,
    val domain: ObservedDomain?,
    /** The underlying transport when known. VPN means only the tunnel is known. */
    val networkInterface: NetworkInterfaceType,
    /** Null when unknown. Behind a VPN, both describe the underlying transport, not the tunnel. */
    val roaming: Boolean?,
    val metered: Boolean?,
    val foreground: ForegroundState,
    /** Set when the platform knows the peer is on-link, which address ranges alone cannot show. */
    val remoteOnLink: Boolean = false,
    val localPort: Int? = null,
    /** IPv4 host behind a network's own NAT64 prefix. The well-known prefix is detected anyway. */
    val customNat64Target: IpAddress? = null,
) {
    init {
        require(listOfNotNull(remotePort, localPort).all { it in 0..65535 }) { "Port out of range" }
        require(
            customNat64Target == null ||
                (remote.family == IpFamily.IPV6 && customNat64Target.family == IpFamily.IPV4),
        ) { "NAT64 maps an IPv6 address to an IPv4 host" }
        require(customNat64Target == null || nat64Target == customNat64Target) {
            "NAT64 target contradicts the well-known prefix"
        }
    }

    val nat64Target: IpAddress? get() = remote.wellKnownNat64Target() ?: customNat64Target

    /** The port offering the service: ours when the peer connects in, the peer's otherwise. */
    val servicePort: Int? get() = if (direction == Direction.INBOUND) localPort else remotePort

    val isLocalNetwork: Boolean
        get() = remoteOnLink || LocalNetwork.contains(remote) ||
            nat64Target?.let(LocalNetwork::contains) == true
}

/**
 * Binds a rule to an app. [sharedUidAcknowledged] must be set before an ALLOW may cover a shared
 * UID, because it would also cover every other package in that UID.
 */
public data class AppScope(
    val packageName: String,
    val signerSha256: String,
    val uid: Int,
    val sharedUidAcknowledged: Boolean = false,
)

/** Null fields mean "any". [ports] is the service port, see [Flow.servicePort]. */
public data class RuleScope(
    val app: AppScope? = null,
    val direction: Direction? = null,
    val ipFamily: IpFamily? = null,
    val cidr: Cidr? = null,
    val domain: DomainPattern? = null,
    val ports: IntRange? = null,
    val protocol: Protocol? = null,
    val networkInterface: NetworkInterfaceType? = null,
    val roaming: Boolean? = null,
    val metered: Boolean? = null,
    val foreground: ForegroundState? = null,
) {
    init {
        require(ports == null || (!ports.isEmpty() && ports.first >= 0 && ports.last <= 65535)) {
            "Bad port range"
        }
        require(ipFamily == null || cidr == null || cidr.base.family == ipFamily) {
            "CIDR and IP family contradict each other"
        }
        require(foreground != ForegroundState.UNKNOWN && networkInterface != NetworkInterfaceType.UNKNOWN) {
            "A rule cannot require UNKNOWN"
        }
    }

    /** Port range, or null when it spans every port and so restricts nothing. Port 0 is reserved. */
    internal val effectivePorts: IntRange? get() = ports?.takeIf { it.first > 1 || it.last < 65535 }

    internal val isNarrowException: Boolean
        get() = app != null || (protocol != null && ports != null && ports.count() <= MAX_EXCEPTION_PORTS)

    private companion object {
        /** Enough for any one service. A wide range would reopen most of the network in lockdown. */
        const val MAX_EXCEPTION_PORTS = 16
    }
}

public data class Rule(
    val id: String,
    val revision: Long,
    val source: RuleSource,
    val action: RuleAction,
    val scope: RuleScope,
    val createdAtMs: Long,
    val expiresAtMs: Long? = null,
) {
    init {
        require(id.isNotBlank()) { "Rule id is required" }
        require(revision >= 0) { "Rule revision is negative" }
        require(expiresAtMs == null || expiresAtMs > createdAtMs) { "Rule expires before creation" }
    }

    /**
     * A temporary grant is inactive before its creation time; a temporary restriction is not.
     * That alone does not stop a clock moved back to between creation and expiry from reviving an
     * expired grant. The caller must delete expired grants and never pass a decreasing time.
     */
    internal fun isActive(nowMs: Long): Boolean {
        val expiry = expiresAtMs ?: return true
        if (nowMs >= expiry) return false
        return action != RuleAction.ALLOW || nowMs >= createdAtMs
    }
}

/** Hard limits. No allow rule or list exception can override the tier-2 members. */
public enum class RestrictionType {
    DENY_ALL, WIFI_ONLY, MOBILE_ONLY, FOREGROUND_ONLY, NO_ROAMING, NO_LAN,

    /** Tier 4: only destinations with an explicit user allow rule are reachable. */
    ALLOWLIST_ONLY,
}

/** [app] null applies the restriction to the whole profile. */
public data class Restriction(val id: String, val type: RestrictionType, val app: AppScope? = null)

public data class DomainLists(
    val revision: Long = 0,
    val block: List<DomainPattern> = emptyList(),
    val allow: List<DomainPattern> = emptyList(),
)

public data class Policy(
    val schemaVersion: Int,
    val revision: Long,
    val userId: Int,
    /** Strict mode refuses any flow whose app cannot be identified. */
    val strict: Boolean,
    val lockdown: Boolean,
    val defaultAction: RuleAction,
    val platformRules: List<Rule> = emptyList(),
    val restrictions: List<Restriction> = emptyList(),
    val userRules: List<Rule> = emptyList(),
    val lists: DomainLists = DomainLists(),
) {
    init {
        require(schemaVersion == SCHEMA_VERSION) { "Unsupported schema version: $schemaVersion" }
        require(revision >= 0) { "Policy revision is negative" }
        require(platformRules.all { it.source == RuleSource.PLATFORM && it.action != RuleAction.ASK }) {
            "Platform rules must come from the platform and be ALLOW or DENY"
        }
        // An ALLOW here overrides lockdown, so it has to name an app or a specific service.
        require(platformRules.all { it.action != RuleAction.ALLOW || it.scope.isNarrowException }) {
            "A platform ALLOW needs an app, or a protocol and a few ports"
        }
        require(userRules.all { it.source == RuleSource.USER }) {
            "User rules cannot claim platform authority"
        }
        val ids = platformRules.map { it.id } + userRules.map { it.id } + restrictions.map { it.id }
        require(ids.size == ids.toSet().size) { "Duplicate rule id" }
    }

    public companion object {
        public const val SCHEMA_VERSION: Int = 1
    }
}

public enum class Verdict { ALLOW, DENY }

public enum class Reason {
    USER_MISMATCH,
    PLATFORM_DENY, PLATFORM_ALLOW,
    LOCKDOWN, UNKNOWN_IDENTITY_STRICT, APP_DENIED, INTERFACE_RESTRICTED, FOREGROUND_REQUIRED,
    ROAMING_RESTRICTED, LAN_RESTRICTED,
    USER_DENY, USER_ALLOW, USER_ASK,
    NOT_IN_ALLOWLIST, LIST_BLOCK,
    DEFAULT_ALLOW, DEFAULT_DENY, DEFAULT_ASK,
}

/** Facts the UI must disclose alongside the verdict. */
public enum class CoverageLabel {
    /** App-scoped policy exists but could not be applied to this flow. */
    APP_POLICY_UNRESOLVED,
    SHARED_UID,

    /** A restriction matched by package, but its signer or UID is out of date. */
    STALE_BINDING,

    /** Domain policy exists but no unambiguous domain is known. */
    DOMAIN_UNRESOLVED,

    /** A domain ALLOW was skipped because only the app vouches for the name. */
    DOMAIN_UNVERIFIED,

    /** The rules depend on the transport, and it is unknown or hidden behind a VPN. */
    INTERFACE_UNRESOLVED,
    ROAMING_UNKNOWN,
    METERED_UNKNOWN,
    FOREGROUND_UNKNOWN,
}

public data class Decision(
    val verdict: Verdict,
    val tier: Int,
    val reason: Reason,
    val matchedId: String?,
    val policyRevision: Long,
    val labels: Set<CoverageLabel>,
    /** Non-null when the caller should notify. Stable, so the caller can notify only once. */
    val promptKey: String?,
)
