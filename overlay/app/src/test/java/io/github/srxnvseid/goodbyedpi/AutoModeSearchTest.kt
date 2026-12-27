package io.github.srxnvseid.goodbyedpi

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoModeSearchTest {
    @Test
    fun incompleteRememberedProfileDoesNotSkipTheOtherProfiles() {
        val nowMs = 1_000_000L
        val remembered = AutoResult(BypassProfile.FAST, 6, nowMs - 60_000L)
        val tried = mutableListOf<String>()

        val result = AutoMode.search(remembered, total = 10, nowMs = nowMs) { mode ->
            tried += mode
            when (mode) {
                BypassProfile.FAST -> 6
                BypassProfile.ALTERNATIVE -> 8
                BypassProfile.STANDARD -> 7
                BypassProfile.CLASSIC -> 5
                else -> 0
            }
        }

        assertEquals(AutoMode.CANDIDATES, tried)
        assertEquals(BypassProfile.ALTERNATIVE, result?.mode)
        assertEquals(8, result?.score)
    }

    @Test
    fun rememberedPerfectProfileIsReusedForUpToOneDay() {
        val nowMs = 1_000_000L
        val remembered = AutoResult(BypassProfile.FAST, 10, nowMs - 60_000L)
        val tried = mutableListOf<String>()

        val result = AutoMode.search(remembered, total = 10, nowMs = nowMs) { mode ->
            tried += mode
            10
        }

        assertEquals(listOf(BypassProfile.FAST), tried)
        assertEquals(BypassProfile.FAST, result?.mode)
        assertEquals(10, result?.score)
    }
}
