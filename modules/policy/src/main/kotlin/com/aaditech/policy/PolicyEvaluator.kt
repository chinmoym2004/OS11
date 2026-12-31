package com.aaditech.policy

/**
 * Reference implementation of the firewall decision order in CLAUDE.md section 4.3.
 *
 * Pure and deterministic: no clock, I/O or caching, and rule order never affects the result.
 * This is an executable specification, not the packet hot path. The golden vectors under
 * contracts/golden/policy bind every other implementation to it.
 */
public object PolicyEvaluator {

    public fun evaluate(policy: Policy, flow: Flow, nowMs: Long): Decision {
        val labels = coverageLabels(policy, flow, nowMs)

        fun decide(
            verdict: Verdict,
            tier: Int,
            reason: Reason,
            id: String? = null,
            stale: Boolean = false,
            prompt: Boolean = false,
        ) = Decision(
            verdict = verdict,
            tier = tier,
            reason = reason,
            matchedId = id,
            policyRevision = policy.revision,
            labels = if (stale) labels + CoverageLabel.STALE_BINDING else labels,
            promptKey = if (prompt) promptKey(flow) else null,
        )

        // Tier 1: platform safety.
        if (flow.userId != policy.userId) return decide(Verdict.DENY, 1, Reason.USER_MISMATCH)
        winner(policy.platformRules, flow, nowMs)?.let { rule ->
            return if (rule.action == RuleAction.ALLOW) {
                decide(Verdict.ALLOW, 1, Reason.PLATFORM_ALLOW, rule.id)
            } else {
                decide(Verdict.DENY, 1, Reason.PLATFORM_DENY, rule.id, isStale(rule.scope.app, flow))
            }
        }

        // Tier 2: lockdown and hard restrictions.
        if (policy.lockdown) return decide(Verdict.DENY, 2, Reason.LOCKDOWN)
        if (policy.strict && flow.app == AppIdentity.Unknown) {
            return decide(Verdict.DENY, 2, Reason.UNKNOWN_IDENTITY_STRICT)
        }
        val applicable = policy.restrictions
            .filter { restrictsApp(it.app, flow.app) }
            .sortedWith(compareBy({ it.type }, { it.id }))
        for (restriction in applicable) {
            val reason = violation(restriction.type, flow) ?: continue
            return decide(Verdict.DENY, 2, reason, restriction.id, isStale(restriction.app, flow))
        }

        // Tier 3: explicit user rules.
        winner(policy.userRules, flow, nowMs)?.let { rule ->
            val stale = isStale(rule.scope.app, flow)
            return when (rule.action) {
                RuleAction.ALLOW -> decide(Verdict.ALLOW, 3, Reason.USER_ALLOW, rule.id)
                RuleAction.DENY -> decide(Verdict.DENY, 3, Reason.USER_DENY, rule.id, stale)
                RuleAction.ASK -> decide(Verdict.DENY, 3, Reason.USER_ASK, rule.id, stale, prompt = true)
            }
        }

        // Tier 4: allowlist-only, then signed lists.
        applicable.firstOrNull { it.type == RestrictionType.ALLOWLIST_ONLY }?.let {
            return decide(Verdict.DENY, 4, Reason.NOT_IN_ALLOWLIST, it.id, isStale(it.app, flow))
        }
        listBlock(policy.lists, flow)?.let {
            return decide(Verdict.DENY, 4, Reason.LIST_BLOCK, it.toString())
        }

        // Tier 5: profile default. ASK denies first; the network thread never waits for UI.
        return when (policy.defaultAction) {
            RuleAction.ALLOW -> decide(Verdict.ALLOW, 5, Reason.DEFAULT_ALLOW)
            RuleAction.DENY -> decide(Verdict.DENY, 5, Reason.DEFAULT_DENY)
            RuleAction.ASK -> decide(Verdict.DENY, 5, Reason.DEFAULT_ASK, prompt = true)
        }
    }

    /**
     * Keeps the matching rules that no other matching rule is strictly narrower than, then lets
     * the most restrictive action win. Overlapping scopes with no containment are ties. A narrower
     * rule that matched only on uncertain facts cannot displace a stricter one.
     */
    private fun winner(rules: List<Rule>, flow: Flow, nowMs: Long): Rule? {
        val matching = rules.filter {
            it.isActive(nowMs) && matches(it.scope, flow, grant = it.action == RuleAction.ALLOW)
        }
        val narrowest = matching.filter { rule ->
            matching.none { other ->
                strictlyContains(rule.scope, other.scope) &&
                    (restrictiveness(other.action) <= restrictiveness(rule.action) ||
                        matches(other.scope, flow, grant = true))
            }
        }
        return narrowest.minWithOrNull(compareBy({ restrictiveness(it.action) }, { it.id }))
    }

    private fun restrictiveness(action: RuleAction): Int = when (action) {
        RuleAction.DENY -> 0
        RuleAction.ASK -> 1
        RuleAction.ALLOW -> 2
    }

    /** With [grant], every fact the scope depends on must be certain. */
    private fun matches(scope: RuleScope, flow: Flow, grant: Boolean): Boolean {
        val appMatches = when {
            scope.app == null -> true
            grant -> grantsApp(scope.app, flow.app)
            else -> restrictsApp(scope.app, flow.app)
        }
        return appMatches &&
            (scope.direction == null || scope.direction == flow.direction) &&
            addressMatches(scope, flow, grant) &&
            (scope.domain == null || usableDomain(flow, grant)?.let(scope.domain::matches) == true) &&
            portMatches(scope.effectivePorts, flow, grant) &&
            (scope.protocol == null || scope.protocol == flow.protocol) &&
            interfaceMatches(scope.networkInterface, flow.networkInterface, grant) &&
            flagMatches(scope.roaming, flow.roaming, grant) &&
            flagMatches(scope.metered, flow.metered, grant) &&
            foregroundMatches(scope.foreground, flow.foreground, grant)
    }

    // The helpers below share one rule: an uncertain fact satisfies a restriction, never a grant.

    private fun flagMatches(required: Boolean?, actual: Boolean?, grant: Boolean): Boolean =
        required == null || required == actual || (actual == null && !grant)

    private fun addressMatches(scope: RuleScope, flow: Flow, grant: Boolean): Boolean {
        if (narrowingCidr(scope) != null && flow.isAnsweredLocally) return false
        val addresses = if (grant) listOf(flow.remote) else listOfNotNull(flow.remote, flow.nat64Target)
        return addresses.any {
            (scope.ipFamily == null || scope.ipFamily == it.family) &&
                (scope.cidr == null || scope.cidr.contains(it))
        }
    }

    private fun portMatches(ports: IntRange?, flow: Flow, grant: Boolean): Boolean {
        if (ports == null) return true
        val port = flow.servicePort ?: return !grant && flow.protocol != Protocol.OTHER
        return port in ports
    }

    private fun interfaceMatches(
        required: NetworkInterfaceType?,
        actual: NetworkInterfaceType,
        grant: Boolean,
    ): Boolean = required == null || required == actual || (!grant && actual.mayHide(required))

    private fun NetworkInterfaceType.mayHide(other: NetworkInterfaceType): Boolean =
        this == NetworkInterfaceType.UNKNOWN ||
            (this == NetworkInterfaceType.VPN && other != NetworkInterfaceType.LOOPBACK)

    private fun foregroundMatches(
        required: ForegroundState?,
        actual: ForegroundState,
        grant: Boolean,
    ): Boolean = required == null || required == actual ||
        (actual == ForegroundState.UNKNOWN && !grant)

    /** Grants need the exact package, signer and UID, and consent before covering a shared UID. */
    private fun grantsApp(scope: AppScope, app: AppIdentity): Boolean =
        app is AppIdentity.Known &&
            app.uid == scope.uid &&
            PackageIdentity(scope.packageName, scope.signerSha256) in app.packages &&
            (!app.isShared || scope.sharedUidAcknowledged)

    /** Restrictions follow the package name, so a changed signer or UID cannot shed them. */
    private fun restrictsApp(scope: AppScope?, app: AppIdentity): Boolean =
        scope == null ||
            (app is AppIdentity.Known && app.packages.any { it.packageName == scope.packageName })

    private fun isStale(scope: AppScope?, flow: Flow): Boolean {
        val app = flow.app
        if (scope == null || app !is AppIdentity.Known) return false
        return app.uid != scope.uid ||
            PackageIdentity(scope.packageName, scope.signerSha256) !in app.packages
    }

    private val Flow.isAnsweredLocally: Boolean get() = domain?.evidence == DomainEvidence.DNS_QUERY

    private fun violation(type: RestrictionType, flow: Flow): Reason? = when (type) {
        RestrictionType.DENY_ALL -> Reason.APP_DENIED
        // Loopback traffic uses no network, so limits on which network to use do not apply to it.
        RestrictionType.WIFI_ONLY -> Reason.INTERFACE_RESTRICTED.takeIf {
            flow.networkInterface !in setOf(NetworkInterfaceType.WIFI, NetworkInterfaceType.LOOPBACK)
        }
        RestrictionType.MOBILE_ONLY -> Reason.INTERFACE_RESTRICTED.takeIf {
            flow.networkInterface !in setOf(NetworkInterfaceType.CELLULAR, NetworkInterfaceType.LOOPBACK)
        }
        RestrictionType.FOREGROUND_ONLY ->
            Reason.FOREGROUND_REQUIRED.takeIf { flow.foreground != ForegroundState.FOREGROUND }
        RestrictionType.NO_ROAMING -> Reason.ROAMING_RESTRICTED.takeIf {
            flow.roaming != false && flow.networkInterface != NetworkInterfaceType.LOOPBACK
        }
        RestrictionType.NO_LAN -> Reason.LAN_RESTRICTED.takeIf { flow.isLocalNetwork && !flow.isAnsweredLocally }
        RestrictionType.ALLOWLIST_ONLY -> null
    }

    /** An exception wins when it is at least as narrow as a matching block entry. */
    private fun listBlock(lists: DomainLists, flow: Flow): DomainPattern? {
        val host = usableDomain(flow) ?: return null
        val exceptions = lists.allow.filter { it.matches(host) }
        return lists.block
            .filter { block -> block.matches(host) && exceptions.none { block.contains(it) } }
            .minByOrNull { it.toString() }
    }

    private fun usableDomain(flow: Flow, grant: Boolean = false): String? = flow.domain
        ?.takeIf { it.evidence != DomainEvidence.AMBIGUOUS && (!grant || it.evidence.mayGrant) }
        ?.name

    private fun strictlyContains(outer: RuleScope, inner: RuleScope): Boolean =
        contains(outer, inner) && !contains(inner, outer)

    private fun contains(outer: RuleScope, inner: RuleScope): Boolean =
        covers(outer.app?.packageName, inner.app?.packageName) &&
            covers(outer.direction, inner.direction) &&
            covers(family(outer), family(inner)) &&
            covers(narrowingCidr(outer), narrowingCidr(inner)) { a, b -> a.contains(b) } &&
            covers(outer.domain, inner.domain) { a, b -> a.contains(b) } &&
            covers(outer.effectivePorts, inner.effectivePorts) { a, b -> a.first <= b.first && a.last >= b.last } &&
            covers(outer.protocol, inner.protocol) &&
            covers(outer.networkInterface, inner.networkInterface) &&
            covers(outer.roaming, inner.roaming) &&
            covers(outer.metered, inner.metered) &&
            covers(outer.foreground, inner.foreground)

    // 0.0.0.0/0 says no more than "IPv4", so both spellings must compare as equal scopes.
    private fun family(scope: RuleScope): IpFamily? = scope.ipFamily ?: scope.cidr?.base?.family

    private fun narrowingCidr(scope: RuleScope): Cidr? = scope.cidr?.takeIf { it.prefix > 0 }

    private fun <T : Any> covers(
        outer: T?,
        inner: T?,
        test: (T, T) -> Boolean = { a, b -> a == b },
    ): Boolean = outer == null || (inner != null && test(outer, inner))

    private fun coverageLabels(policy: Policy, flow: Flow, nowMs: Long): Set<CoverageLabel> = buildSet {
        val active = (policy.platformRules + policy.userRules).filter { it.isActive(nowMs) }
        val app = flow.app
        // Policy for other apps says nothing about this flow.
        val rules = active.filter { restrictsApp(it.scope.app, app) }
        val restrictions = policy.restrictions.filter { restrictsApp(it.app, app) }.map { it.type }
        if (app == AppIdentity.Unknown &&
            (active.any { it.scope.app != null } || policy.restrictions.any { it.app != null })
        ) {
            add(CoverageLabel.APP_POLICY_UNRESOLVED)
        }
        if (app is AppIdentity.Known && app.isShared) add(CoverageLabel.SHARED_UID)
        if (usableDomain(flow) == null &&
            (rules.any { it.scope.domain != null } || policy.lists.block.isNotEmpty())
        ) {
            add(CoverageLabel.DOMAIN_UNRESOLVED)
        }
        if (flow.domain != null && !flow.domain.evidence.mayGrant && rules.any { rule ->
                rule.action == RuleAction.ALLOW &&
                    usableDomain(flow)?.let { rule.scope.domain?.matches(it) } == true
            }
        ) {
            add(CoverageLabel.DOMAIN_UNVERIFIED)
        }
        val actual = flow.networkInterface
        if (rules.any { rule ->
                rule.scope.networkInterface?.let { it != actual && actual.mayHide(it) } == true
            } ||
            (actual in setOf(NetworkInterfaceType.VPN, NetworkInterfaceType.UNKNOWN) &&
                restrictions.any { it in INTERFACE_RESTRICTIONS })
        ) {
            add(CoverageLabel.INTERFACE_UNRESOLVED)
        }
        if (flow.roaming == null &&
            (rules.any { it.scope.roaming != null } || RestrictionType.NO_ROAMING in restrictions)
        ) {
            add(CoverageLabel.ROAMING_UNKNOWN)
        }
        if (flow.metered == null && rules.any { it.scope.metered != null }) add(CoverageLabel.METERED_UNKNOWN)
        if (flow.foreground == ForegroundState.UNKNOWN &&
            (rules.any { it.scope.foreground != null } || RestrictionType.FOREGROUND_ONLY in restrictions)
        ) {
            add(CoverageLabel.FOREGROUND_UNKNOWN)
        }
    }

    private val INTERFACE_RESTRICTIONS = setOf(RestrictionType.WIFI_ONLY, RestrictionType.MOBILE_ONLY)

    // Uses only names the app cannot invent, and the whole identity because UIDs are reused. It can still rotate addresses or lookups, so the
    // caller must also cap prompts per app.
    private fun promptKey(flow: Flow): String {
        val app = when (val id = flow.app) {
            AppIdentity.Unknown -> "unknown"
            is AppIdentity.Known -> id.packages.map { "${it.packageName}:${it.signerSha256}" }.sorted()
                .joinToString(",", prefix = "${id.uid}:")
        }
        return "${flow.userId}|$app|${flow.direction}|${usableDomain(flow, grant = true) ?: flow.remote}"
    }
}
