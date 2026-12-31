package com.aaditech.policy

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invariants checked over reproducible random policies. */
class PolicyPropertyTest {
    private val now = 1_000L
    private val rounds = 20_000

    @Test
    fun ruleOrderNeverChangesTheDecision() = forEachSample { random, policy, flow ->
        val shuffled = policy.copy(
            platformRules = policy.platformRules.shuffled(random),
            restrictions = policy.restrictions.shuffled(random),
            userRules = policy.userRules.shuffled(random),
            lists = policy.lists.copy(block = policy.lists.block.shuffled(random)),
        )
        assertEquals(evaluate(policy, flow), evaluate(shuffled, flow))
    }

    @Test
    fun lockdownAllowsNothingButPlatformExceptions() = forEachSample { _, policy, flow ->
        val decision = evaluate(policy.copy(lockdown = true), flow)
        if (decision.verdict == Verdict.ALLOW) assertEquals(Reason.PLATFORM_ALLOW, decision.reason)
    }

    @Test
    fun strictNeverAllowsUnknownIdentityWithoutAPlatformException() = forEachSample { _, policy, flow ->
        val decision = evaluate(policy.copy(strict = true), flow.copy(app = AppIdentity.Unknown))
        if (decision.verdict == Verdict.ALLOW) assertEquals(Reason.PLATFORM_ALLOW, decision.reason)
    }

    @Test
    fun addingARestrictionNeverAllowsMore() = forEachSample { random, policy, flow ->
        val before = evaluate(policy, flow)
        val extra = Restriction("extra", RestrictionType.entries.random(random), app(random).takeIf { random.nextBoolean() })
        val after = evaluate(policy.copy(restrictions = policy.restrictions + extra), flow)
        if (before.verdict == Verdict.DENY) assertEquals(Verdict.DENY, after.verdict)
    }

    /** Two spellings of one scope must tie, or an ALLOW could outrank an equally wide DENY. */
    @Test
    fun equivalentScopesDecideAlike() = forEachSample { random, policy, flow ->
        fun respell(scope: RuleScope): RuleScope {
            val family = scope.ipFamily
            val any = if (family == IpFamily.IPV4) "0.0.0.0/0" else "::/0"
            return scope.copy(
                cidr = scope.cidr ?: family?.let { Cidr.parse(any) },
                ports = scope.ports ?: random.nextInt(2)..65535,
            )
        }
        val respelled = policy.copy(
            userRules = policy.userRules.map { if (random.nextBoolean()) it.copy(scope = respell(it.scope)) else it },
        )
        assertEquals(evaluate(policy, flow), evaluate(respelled, flow))
    }

    /** If a flow is allowed while a fact is unknown, no value of that fact may be one that denies it. */
    @Test
    fun unknownFactsNeverGrant() = forEachSample { _, policy, flow ->
        fun check(unknown: Flow, known: List<Flow>) {
            if (evaluate(policy, unknown).verdict == Verdict.DENY) return
            for (candidate in known) assertEquals(Verdict.ALLOW, evaluate(policy, candidate).verdict)
        }
        val flags = listOf(true, false)
        check(flow.copy(roaming = null), flags.map { flow.copy(roaming = it) })
        check(flow.copy(metered = null), flags.map { flow.copy(metered = it) })
        check(flow.copy(foreground = ForegroundState.UNKNOWN), ForegroundState.entries.map { flow.copy(foreground = it) })
        check(
            flow.copy(networkInterface = NetworkInterfaceType.UNKNOWN),
            NetworkInterfaceType.entries.map { flow.copy(networkInterface = it) },
        )
    }

    @Test
    fun appSuppliedNamesNeverGrant() = forEachSample { _, policy, flow ->
        val named = flow.copy(domain = ObservedDomain("a.example.com", DomainEvidence.TLS_SNI))
        val decision = evaluate(policy, named)
        if (decision.reason == Reason.USER_ALLOW) {
            assertNull(policy.userRules.single { it.id == decision.matchedId }.scope.domain)
        }
    }

    @Test
    fun onlyAskDecisionsPrompt() = forEachSample { _, policy, flow ->
        val decision = evaluate(policy, flow)
        val asks = decision.reason == Reason.USER_ASK || decision.reason == Reason.DEFAULT_ASK
        assertEquals(asks, decision.promptKey != null)
        if (asks) assertEquals(Verdict.DENY, decision.verdict)
    }

    @Test
    fun invalidPoliciesAreRejected() {
        val valid = policy(Random(1))
        val rule = Rule("x", 0, RuleSource.USER, RuleAction.ALLOW, RuleScope(), 0)
        fun rejects(build: () -> Any) = assertThrows(IllegalArgumentException::class.java) { val unused = build() }
        rejects { valid.copy(schemaVersion = 2) }
        rejects { valid.copy(userRules = listOf(rule, rule)) }
        rejects { valid.copy(userRules = listOf(rule.copy(source = RuleSource.PLATFORM))) }
        rejects { valid.copy(platformRules = listOf(rule)) }
        rejects { rule.copy(createdAtMs = 5, expiresAtMs = 5) }
        rejects { RuleScope(ports = 10..5) }
        rejects { RuleScope(ports = 0..65536) }
        rejects { RuleScope(foreground = ForegroundState.UNKNOWN) }
        rejects { RuleScope(networkInterface = NetworkInterfaceType.UNKNOWN) }
        rejects { RuleScope(ipFamily = IpFamily.IPV6, cidr = Cidr.parse("10.0.0.0/8")) }
        val exception = rule.copy(source = RuleSource.PLATFORM)
        rejects { valid.copy(platformRules = listOf(exception)) }
        fun platformAllow(ports: IntRange) =
            valid.copy(platformRules = listOf(exception.copy(scope = RuleScope(protocol = Protocol.UDP, ports = ports))))
        for (ports in listOf(0..65535, 1..65535, 2..65535, 0..65534, 100..116)) rejects { platformAllow(ports) }
        platformAllow(100..115)
        val nat64 = flow(Random(1)).copy(remote = checkNotNull(IpAddress.parse("64:ff9b::a01:203")))
        rejects { nat64.copy(customNat64Target = IpAddress.parse("203.0.113.9")) }
        assertEquals(IpAddress.parse("10.1.2.3"), nat64.nat64Target)
        rejects { DomainPattern.of(DomainMatch.SUFFIX, "*.example.com") }
        rejects { ObservedDomain("Example.com", DomainEvidence.TLS_SNI) }
    }

    @Test
    fun addressParsingAcceptsLiteralsOnly() {
        val bad = listOf(
            "localhost", "example.com", "1.2.3", "1.2.3.256", "01.2.3.4", "1.2.3.4.5", "", "fe80::1%en0",
            "::g", "1::2::3", "[::1]", "127.1",
        )
        for (text in bad) assertNull(text, IpAddress.parse(text))
        assertEquals(IpAddress.parse("10.0.0.1"), IpAddress.parse("::ffff:10.0.0.1"))
        for (text in listOf("10.0.0.0", "10.0.0.0/33", "10.0.0.0/-1", "::/129", "::ffff:10.0.0.0/24", "::ffff:0:0/96", "10.0.0.0/8/8")) {
            assertThrows(IllegalArgumentException::class.java) { Cidr.parse(text) }
        }
        val slash23 = Cidr.parse("10.0.2.0/23")
        assertTrue(slash23.contains(checkNotNull(IpAddress.parse("10.0.3.255"))))
        assertTrue(!slash23.contains(checkNotNull(IpAddress.parse("10.0.4.0"))))
    }

    private fun evaluate(policy: Policy, flow: Flow) = PolicyEvaluator.evaluate(policy, flow, now)

    private fun forEachSample(check: (Random, Policy, Flow) -> Unit) {
        val random = Random(20261230)
        repeat(rounds) { check(random, policy(random), flow(random)) }
    }

    private val hosts = listOf("example.com", "a.example.com", "ads.a.example.com", "other.test")
    private val cidrs = listOf("0.0.0.0/0", "10.0.0.0/8", "10.1.2.3/32", "203.0.113.0/24", "::/0", "2001:db8::/32")

    private fun <T> Random.maybe(make: Random.() -> T): T? = if (nextInt(4) == 0) make() else null

    private fun app(random: Random) = AppScope(
        "pkg${random.nextInt(3)}", "s${random.nextInt(2)}", 10_000 + random.nextInt(3), random.nextBoolean(),
    )

    private fun pattern(random: Random) =
        DomainPattern.of(DomainMatch.entries.random(random), hosts.random(random))

    private fun scope(random: Random): RuleScope {
        val cidr = random.maybe { Cidr.parse(cidrs.random(this)) }
        val family = random.maybe { cidr?.base?.family ?: IpFamily.entries.random(this) }
        return scopeWithoutAddress(random).copy(cidr = cidr, ipFamily = family)
    }

    private fun scopeWithoutAddress(random: Random) = RuleScope(
        app = random.maybe { app(this) },
        direction = random.maybe { Direction.entries.random(this) },
        domain = random.maybe { pattern(this) },
        ports = random.maybe { listOf(0..65535, 1..65535, 2..65535, 443..443, 1..1024).random(this) },
        protocol = random.maybe { Protocol.entries.random(this) },
        networkInterface = random.maybe { (NetworkInterfaceType.entries - NetworkInterfaceType.UNKNOWN).random(this) },
        roaming = random.maybe { nextBoolean() },
        metered = random.maybe { nextBoolean() },
        foreground = random.maybe { listOf(ForegroundState.FOREGROUND, ForegroundState.BACKGROUND).random(this) },
    )

    private fun rules(random: Random, prefix: String, source: RuleSource, max: Int) =
        List(random.nextInt(max)) {
            val actions = if (source == RuleSource.USER) RuleAction.entries else listOf(RuleAction.ALLOW, RuleAction.DENY)
            val action = actions.random(random)
            var scope = scope(random)
            if (source == RuleSource.PLATFORM && action == RuleAction.ALLOW) scope = scope.copy(app = app(random))
            Rule("$prefix$it", 0, source, action, scope, 500, random.maybe { nextLong(501, 1_500) })
        }

    private fun policy(random: Random) = Policy(
        schemaVersion = 1,
        revision = 1,
        userId = 0,
        strict = random.nextInt(4) == 0,
        lockdown = random.nextInt(8) == 0,
        defaultAction = RuleAction.entries.random(random),
        platformRules = rules(random, "p", RuleSource.PLATFORM, 2),
        restrictions = List(random.nextInt(3)) {
            Restriction("r$it", RestrictionType.entries.random(random), app(random).takeIf { random.nextInt(4) != 0 })
        },
        userRules = rules(random, "u", RuleSource.USER, 6),
        lists = DomainLists(
            block = List(random.nextInt(3)) { pattern(random) },
            allow = List(random.nextInt(3)) { pattern(random) },
        ),
    )

    private fun flow(random: Random) = Flow(
        userId = 0,
        app = if (random.nextInt(5) == 0) {
            AppIdentity.Unknown
        } else {
            AppIdentity.Known(
                10_000 + random.nextInt(3),
                List(1 + random.nextInt(2)) { PackageIdentity("pkg${random.nextInt(3)}", "s${random.nextInt(2)}") }.toSet(),
            )
        },
        direction = Direction.entries.random(random),
        protocol = Protocol.entries.random(random),
        remote = checkNotNull(IpAddress.parse(listOf("10.1.2.3", "203.0.113.9", "2001:db8::1", "198.51.100.1", "64:ff9b::a01:203").random(random))),
        localPort = random.maybe { 22 },
        remotePort = random.maybe { 443 },
        domain = random.maybe { ObservedDomain(hosts.random(this), DomainEvidence.entries.random(this)) },
        networkInterface = NetworkInterfaceType.entries.random(random),
        roaming = listOf(true, false, null).random(random),
        metered = listOf(true, false, null).random(random),
        foreground = ForegroundState.entries.random(random),
    )
}
