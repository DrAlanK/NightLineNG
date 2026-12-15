package com.nightline.ng.core.smartconnect

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Transparent pre-test candidate scoring (Blueprint Section 6.2.3):
 *
 * score = 40*reachable + 20*tlsOk + 15*historySuccessRate
 *       + 10*(1 - min(rttMs,600)/600) + 10*familyMatch + 5*userPinned
 *       - 25*recentFailure - 10*experimentalVariant
 *
 * The score only orders candidates before the real tunnel test; it never picks
 * the winner. A null [reachable] or [tlsOk] means "not measured" (a UDP profile
 * has no TCP connect, TLS is proven by the tunnel test itself) and earns half
 * of that term instead of being treated as a failure or a success.
 */
object CandidateScorer {

    fun score(
        reachable: Boolean?,
        tlsOk: Boolean?,
        historySuccessRate: Double,
        rttMs: Long,
        familyMatch: Boolean = true,
        userPinned: Boolean = false,
        recentFailure: Boolean = false,
        experimentalVariant: Boolean = false
    ): Int {
        val r = when (reachable) { true -> 40.0; false -> 0.0; null -> 20.0 }
        val t = when (tlsOk) { true -> 20.0; false -> 0.0; null -> 10.0 }
        val h = 15.0 * historySuccessRate.coerceIn(0.0, 1.0)
        val latency = 10.0 * (1.0 - min(rttMs.coerceAtLeast(0L), 600L) / 600.0)
        val fam = if (familyMatch) 10.0 else 0.0
        val pin = if (userPinned) 5.0 else 0.0
        val failPenalty = if (recentFailure) 25.0 else 0.0
        val expPenalty = if (experimentalVariant) 10.0 else 0.0
        return (r + t + h + latency + fam + pin - failPenalty - expPenalty).roundToInt()
    }

    /** A test result older than this is not evidence any more (Aether: 120s). */
    const val FRESH_RESULT_MS = 120_000L

    fun isFresh(testedAtMillis: Long?, nowMillis: Long = System.currentTimeMillis()): Boolean =
        testedAtMillis != null && nowMillis - testedAtMillis in 0..FRESH_RESULT_MS

    /**
     * Anti-flap switch rule: a new node must beat the current one by at least
     * max(50ms, 20%) on its own, or max(20ms, 10%) after a manual test
     * (Aether). ZedSecure's in-core auto-select margin is the same idea; here
     * it is visible Kotlin instead of a core we do not ship. A dead current
     * node always loses to a live candidate.
     */
    fun shouldSwitch(currentMs: Int, candidateMs: Int, manualTest: Boolean = false): Boolean {
        if (candidateMs <= 0) return false
        if (currentMs <= 0) return true
        val floorMs = if (manualTest) 20.0 else 50.0
        val fraction = if (manualTest) 0.10 else 0.20
        val required = maxOf(floorMs, currentMs * fraction)
        return currentMs - candidateMs >= required
    }
}
