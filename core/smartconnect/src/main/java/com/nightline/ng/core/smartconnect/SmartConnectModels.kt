package com.nightline.ng.core.smartconnect

import com.nightline.ng.engines.api.EngineType

enum class ProbeKind { NETWORK, CLOCK, DNS, HTTPS, TCP }
enum class ProbeStatus { OK, WARN, FAIL, SKIPPED }
enum class FailureKind { DNS, TCP, TLS, PROTOCOL, TIMEOUT, CONFIG }

data class ProbeResult(
    val kind: ProbeKind,
    val status: ProbeStatus,
    val latencyMs: Long? = null,
    val detailCode: String,
    val atEpochMs: Long = System.currentTimeMillis()
)

data class Candidate(
    val id: String,
    val profileId: String,
    val profileName: String,
    val engine: EngineType,
    /** "as-is" or "fragment". */
    val variant: String,
    /** True only for the fragment variant; the UI passes this as useFragment. */
    val experimental: Boolean,
    val score: Int,
    val reasons: List<String>,
    /** Measured TCP connect time, null when skipped (UDP) or not probed. */
    val tcpMs: Int? = null,
    /** Measured delay inside a real tunnel test, null when untested or failed. */
    val realDelayMs: Int? = null
)

data class CandidateTest(
    val candidateId: String,
    val ok: Boolean,
    val realDelayMs: Long? = null,
    val failure: FailureKind? = null
)

sealed interface SmartState {
    data object Idle : SmartState
    data class Probing(val done: List<ProbeResult>) : SmartState

    /**
     * [best] always passed a real tunnel test, and [realDelayMs] is that
     * measurement (the same value as best.realDelayMs). [alternatives] are the
     * other candidates of this run that either passed too or were not needed;
     * failed candidates are not offered as alternatives.
     */
    data class Recommended(
        val best: Candidate,
        val probes: List<ProbeResult>,
        val realDelayMs: Int? = null,
        val alternatives: List<Candidate> = emptyList()
    ) : SmartState

    data class Failed(val reason: String, val probes: List<ProbeResult>) : SmartState
}
