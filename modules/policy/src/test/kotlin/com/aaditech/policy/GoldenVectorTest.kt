package com.aaditech.policy

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoldenVectorTest {
    private val dir = File(checkNotNull(System.getProperty("golden.dir")), "v1")

    private fun load(name: String) = JSONObject(File(dir, name).readText())
        .also { assertEquals(Policy.SCHEMA_VERSION, it.getInt("schemaVersion")) }

    @Test
    fun decisions() {
        val root = load("decisions.json")
        val cases = root.getJSONArray("cases").objects()
        assertTrue("Vector file looks truncated", cases.size >= 50)
        assertEquals("Case names must be unique", cases.size, cases.map { it.getString("name") }.toSet().size)

        val failures = cases.mapNotNull { case ->
            val expect = case.getJSONObject("expect")
            val policy = merge(root.getJSONObject("basePolicy"), case.optJSONObject("policy")).toPolicy()
            val flow = merge(root.getJSONObject("baseFlow"), case.optJSONObject("flow")).toFlow()
            val expected = Decision(
                verdict = Verdict.valueOf(expect.getString("verdict")),
                tier = expect.getInt("tier"),
                reason = Reason.valueOf(expect.getString("reason")),
                matchedId = expect.stringOrNull("matchedId"),
                policyRevision = policy.revision,
                labels = expect.optJSONArray("labels")?.map { CoverageLabel.valueOf(it as String) }
                    .orEmpty().toSet(),
                promptKey = expect.stringOrNull("promptKey"),
            )
            val actual = PolicyEvaluator.evaluate(policy, flow, root.getLong("nowMs"))
            if (actual == expected) null else "${case.getString("name")}\n  want $expected\n  got  $actual"
        }
        assertTrue(failures.joinToString("\n", prefix = "\n"), failures.isEmpty())
    }

    @Test
    fun everyReasonHasAVector() {
        val covered = load("decisions.json").getJSONArray("cases").objects()
            .map { it.getJSONObject("expect").getString("reason") }.toSet()
        assertEquals(emptySet<String>(), Reason.entries.map { it.name }.toSet() - covered)
    }

    @Test
    fun domainNormalization() {
        for (case in load("domains.json").getJSONArray("normalize").objects()) {
            assertEquals(case.toString(), case.stringOrNull("out"), DomainName.normalize(case.getString("in")))
        }
    }

    @Test
    fun domainMatching() {
        for (case in load("domains.json").getJSONArray("match").objects()) {
            assertEquals(case.toString(), case.getBoolean("expect"), case.toPattern().matches(case.getString("host")))
        }
    }
}

private fun merge(base: JSONObject, override: JSONObject?): JSONObject {
    val merged = JSONObject(base.toString())
    override?.keySet()?.forEach { merged.put(it, override.get(it)) }
    return merged
}

private fun JSONArray.objects(): List<JSONObject> = map { it as JSONObject }

private fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else getString(key)

private inline fun <reified E : Enum<E>> JSONObject.enumOrNull(key: String): E? =
    stringOrNull(key)?.let { enumValueOf<E>(it) }

private fun JSONObject.boolOrNull(key: String): Boolean? = if (isNull(key)) null else getBoolean(key)

private fun JSONObject.toPattern() =
    DomainPattern.of(DomainMatch.valueOf(getString("match")), getString("name"))

private fun JSONObject.toAppScope() = AppScope(
    packageName = getString("packageName"),
    signerSha256 = getString("signerSha256"),
    uid = getInt("uid"),
    sharedUidAcknowledged = optBoolean("sharedUidAcknowledged"),
)

private fun JSONObject.toScope() = RuleScope(
    app = optJSONObject("app")?.toAppScope(),
    direction = enumOrNull<Direction>("direction"),
    ipFamily = enumOrNull<IpFamily>("ipFamily"),
    cidr = stringOrNull("cidr")?.let(Cidr::parse),
    domain = optJSONObject("domain")?.toPattern(),
    ports = optJSONArray("ports")?.let { it.getInt(0)..it.getInt(1) },
    protocol = enumOrNull<Protocol>("protocol"),
    networkInterface = enumOrNull<NetworkInterfaceType>("networkInterface"),
    roaming = boolOrNull("roaming"),
    metered = boolOrNull("metered"),
    foreground = enumOrNull<ForegroundState>("foreground"),
)

private fun JSONObject.rules(key: String, source: RuleSource) =
    optJSONArray(key)?.objects().orEmpty().map {
        Rule(
            id = it.getString("id"),
            revision = it.optLong("revision", 0),
            source = source,
            action = RuleAction.valueOf(it.getString("action")),
            scope = it.getJSONObject("scope").toScope(),
            createdAtMs = it.optLong("createdAtMs", 0),
            expiresAtMs = if (it.isNull("expiresAtMs")) null else it.getLong("expiresAtMs"),
        )
    }

private fun JSONObject.toPolicy() = Policy(
    schemaVersion = getInt("schemaVersion"),
    revision = getLong("revision"),
    userId = getInt("userId"),
    strict = getBoolean("strict"),
    lockdown = getBoolean("lockdown"),
    defaultAction = RuleAction.valueOf(getString("defaultAction")),
    platformRules = rules("platformRules", RuleSource.PLATFORM),
    restrictions = optJSONArray("restrictions")?.objects().orEmpty().map {
        Restriction(it.getString("id"), RestrictionType.valueOf(it.getString("type")), it.optJSONObject("app")?.toAppScope())
    },
    userRules = rules("userRules", RuleSource.USER),
    lists = optJSONObject("lists")?.let { lists ->
        DomainLists(
            revision = lists.optLong("revision", 0),
            block = lists.optJSONArray("block")?.objects().orEmpty().map { it.toPattern() },
            allow = lists.optJSONArray("allow")?.objects().orEmpty().map { it.toPattern() },
        )
    } ?: DomainLists(),
)

private fun JSONObject.toFlow() = Flow(
    userId = getInt("userId"),
    app = optJSONObject("app")?.let { app ->
        AppIdentity.Known(
            app.getInt("uid"),
            app.getJSONArray("packages").objects()
                .map { PackageIdentity(it.getString("packageName"), it.getString("signerSha256")) }.toSet(),
        )
    } ?: AppIdentity.Unknown,
    direction = Direction.valueOf(getString("direction")),
    protocol = Protocol.valueOf(getString("protocol")),
    remote = checkNotNull(IpAddress.parse(getString("remote"))),
    remotePort = if (isNull("remotePort")) null else getInt("remotePort"),
    localPort = if (isNull("localPort")) null else getInt("localPort"),
    domain = optJSONObject("domain")?.let {
        ObservedDomain(it.getString("name"), DomainEvidence.valueOf(it.getString("evidence")))
    },
    networkInterface = NetworkInterfaceType.valueOf(getString("networkInterface")),
    roaming = boolOrNull("roaming"),
    metered = boolOrNull("metered"),
    foreground = ForegroundState.valueOf(getString("foreground")),
    remoteOnLink = optBoolean("remoteOnLink"),
    customNat64Target = stringOrNull("customNat64Target")?.let { checkNotNull(IpAddress.parse(it)) },
)
