package com.nightline.ng.data.network

import com.nightline.ng.engines.api.ProfileConfig

/**
 * Who wins a one-shot auto-select sweep.
 *
 * sing-box's urltest keeps the current outbound unless a challenger beats it
 * by its tolerance, which is right for a group re-testing every few minutes.
 * This is a sweep the user asked for once, so the strict lowest real delay
 * wins; a failure (a non-positive result) or a profile that was not tested
 * can never win, and no stored or TCP number is consulted. Ties go to the
 * better recorded success rate, then to the name, so the same sweep always
 * picks the same node.
 */
object AutoSelectPolicy {

    fun winner(candidates: List<ProfileConfig>, results: Map<String, Int>): ProfileConfig? =
        candidates
            .filter { (results[it.id] ?: -1) > 0 }
            .minWithOrNull(
                compareBy<ProfileConfig> { results.getValue(it.id) }
                    .thenByDescending { successRate(it) }
                    .thenBy { it.name.lowercase() }
                    .thenBy { it.id }
            )

    private fun successRate(profile: ProfileConfig): Double {
        val total = profile.successCount + profile.failureCount
        return if (total <= 0) 0.5 else profile.successCount.toDouble() / total.toDouble()
    }
}
