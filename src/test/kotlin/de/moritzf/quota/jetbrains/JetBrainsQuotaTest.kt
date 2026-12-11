package de.moritzf.quota.jetbrains

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class JetBrainsQuotaTest {
    @Test
    fun cliBalancesAreCreditsAndUnknownFieldsRemainInRawJson() {
        val raw =
            """
            {
              "license_name":"Work", "unknown_pool":{"available":"3"},
              "tariff_quota":{"current":"7.02","maximum":"200","available":"192.98"},
              "top_up_quota":{"current":"2","maximum":"50","available":"48"},
              "refill_next":1793491199999
            }
            """
                .trimIndent()
        val quota = parseJetBrainsCliQuota(raw)
        assertEquals("Work", quota.accessName)
        assertEquals(JetBrainsCreditPool(7.02, 200.0, 192.98), quota.period)
        assertEquals(JetBrainsCreditPool(2.0, 50.0, 48.0), quota.topUp)
        assertEquals(Instant.fromEpochMilliseconds(1793491199999), quota.resetsAt)
        assertEquals(raw, quota.rawJson)
        assertTrue(quota.rawJson!!.contains("unknown_pool"))
    }

    @Test
    fun camelCaseAndLegacyNumbersAreSupportedWithoutMixingTopUps() {
        val quota =
            parseJetBrainsCliQuota(
                """{"licenseName":"Personal","tariffQuota":{"current":2,"maximum":10,"available":8},"topUpQuota":{"available":3}}""",
            )
        assertEquals(0.2, quota.usageFraction())
        assertEquals(3.0, quota.topUp?.remaining)
        assertNull(quota.resetsAt)
        val legacy = parseJetBrainsCliQuota("""{"usedDollars":"12.5","maxDollars":"10"}""")
        assertEquals(0.0, legacy.period?.remaining)
        assertEquals(1.0, legacy.usageFraction())
        assertEquals(
            legacy.period,
            parseJetBrainsCliQuota(
                    """{"usedDollars":"12.5","maxDollars":"10","tariffQuota":null,"topUpQuota":null}""",
                )
                .period,
        )
        assertFailsWith<JetBrainsQuotaException> {
            parseJetBrainsCliQuota("""{"usedDollars":2,"maxDollars":10,"topUpQuota":{}}""")
        }
    }

    @Test
    fun nativeQuotaUsesInternalCreditScaleAndRefillOnlyForReset() {
        val quota =
            """
            {"current":{"until":9999999999999,
              "tariffQuota":{"current":{"amount":"200000"},"maximum":{"amount":"1000000"},
              "available":{"amount":"800000"}},
              "topUpQuota":{"available":{"amount":"450000"}},
              "providerFutureField":true}}
            """
                .trimIndent()
        val refill =
            """{"current":{"next":1793491199999,"tariff":{"period":{"millis":2592000000}}}}"""
        val result =
            parseJetBrainsNativeQuota(
                quota,
                refill,
                "Personal",
                """{"quota":$quota,"refill":$refill}""",
            )
        assertEquals(JetBrainsCreditPool(2.0, 10.0, 8.0), result.period)
        assertEquals(4.5, result.topUp?.remaining)
        assertEquals(Instant.fromEpochMilliseconds(1793491199999), result.resetsAt)
        assertEquals(2592000000L, result.periodMillis)
        assertTrue(result.rawJson!!.contains("providerFutureField"))
        assertNull(parseJetBrainsNativeQuota(quota, null, null, quota).resetsAt)
        val noTopUp = """{"current":{"current":200000,"maximum":1000000,"topUpQuota":null}}"""
        assertEquals(8.0, parseJetBrainsNativeQuota(noTopUp, null, null, noTopUp).period?.remaining)
    }

    @Test
    fun malformedAndZeroAmountsRemainDistinctFromMissingBalances() {
        val quota =
            parseJetBrainsCliQuota("""{"tariff_quota":{"current":0,"maximum":0,"available":0}}""")
        assertEquals(0.0, quota.period?.remaining)
        assertNull(quota.usageFraction())
        val error =
            assertFailsWith<JetBrainsQuotaException> {
                parseJetBrainsCliQuota("""{"tariff_quota":{"current":"NaN","maximum":-1}}""")
            }
        assertTrue(error.rawBody!!.contains("NaN"))
    }
}
