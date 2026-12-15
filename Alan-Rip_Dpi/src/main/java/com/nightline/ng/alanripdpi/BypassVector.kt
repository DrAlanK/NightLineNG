/*
 * Copyright (c) 2026 DrAlanK (https://github.com/DrAlanK/Alan-RIP-Dpi-Android)
 * Exact port of VECTOR_REGISTRY & AUTOPILOT_PRIORITY_IDS from Alan-RIP-Dpi (models.py).
 */
package com.nightline.ng.alanripdpi

import com.nightline.ng.engines.api.EngineType
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.api.ProfileKind

data class BypassVector(
    val vectorId: String,
    val codeName: String,
    val family: String,
    val summary: String,
    val preamble: String = "none",
    val outerVersion: Int = 0x0304,
    val urgentMode: String = "none",
    val forwardCuts: List<Int> = emptyList(),
    val secondUrgentDelta: Int = 0,
    val splitMode: String = "none",
    val coalesceFlight2: Boolean = true,
    val fragSliceMin: Int = 0,
    val fragSliceMax: Int = 0,
    val fragDelayMinMs: Int = 0,
    val fragDelayMaxMs: Int = 0,
    val fragFlights: Int = 1,
    val recordEnvelope: String = "none",
    val uplinkOobShield: Boolean = false,
    val uplinkMssClamp: Int = 0,
    val tailAnchorBytes: Int = 0,
    val hybridMode: String = "none"
)

object AlanRipDpiRegistry {

    const val CREDIT = "DrAlanK/Alan-RIP-Dpi-Android (https://github.com/DrAlanK/Alan-RIP-Dpi-Android)"

    val AUTOPILOT_PRIORITY_IDS: List<String> = listOf(
        "VEC-27", "VEC-28", "VEC-24", "VEC-25", "VEC-26", "VEC-19",
        "VEC-20", "VEC-21", "VEC-22", "VEC-01", "VEC-18", "VEC-17",
        "VEC-23", "VEC-04", "VEC-02", "VEC-03", "VEC-05", "VEC-06",
        "VEC-07", "VEC-08", "VEC-09", "VEC-10", "VEC-15", "VEC-16",
        "VEC-11", "VEC-13", "VEC-14", "VEC-12", "VEC-00"
    )

    val VECTOR_REGISTRY: List<BypassVector> = listOf(
        BypassVector("VEC-01", "Adaptive Core Alpha", "PROPRIETARY", "Primary structural stream desync with stride slicing", "none", 0x0304, "sni_tag", listOf(400), coalesceFlight2 = true),
        BypassVector("VEC-02", "Adaptive Core Sigma", "PROPRIETARY", "Mid-label structural alignment with stride slicing", "none", 0x0304, "mid_host", listOf(400), coalesceFlight2 = true),
        BypassVector("VEC-03", "Dual-Phase Boundary", "PROPRIETARY", "Bimodal boundary pointer with forward delta offset", "none", 0x0304, "sni_tag", secondUrgentDelta = 400, coalesceFlight2 = true),
        BypassVector("VEC-04", "Preamble Fusion + Stride", "PROPRIETARY", "Empty TLS 1.3 record fusion with forward stride cut", "zero0304", 0x0304, "sni_tag", listOf(400), coalesceFlight2 = true),
        BypassVector("VEC-05", "Stepped Cascade 200/400", "PROPRIETARY", "Multi-stage forward window segmentation", "none", 0x0304, "sni_tag", listOf(200, 400), coalesceFlight2 = true),
        BypassVector("VEC-06", "Dual-Tag Vector", "PROPRIETARY", "Dual structural header offset alignment", "none", 0x0304, "dual", listOf(400), coalesceFlight2 = true),
        BypassVector("VEC-07", "Length-Field Desync", "PROPRIETARY", "Extension list length boundary segmentation", "none", 0x0304, "sni_len", listOf(400), coalesceFlight2 = true),
        BypassVector("VEC-08", "Zero-Drift Dual Preamble", "COALESCE", "Sequence-aligned dual empty record coalescing", "2xzero", 0x0304, "none", listOf(400), coalesceFlight2 = true),
        BypassVector("VEC-09", "Atomic Mid-SNI Record Split", "COALESCE", "Single-buffer TLS record split with forward stride", "zero0304", 0x0304, "none", listOf(400), splitMode = "1pkt_midsni", coalesceFlight2 = true),
        BypassVector("VEC-10", "Tri-Stage Structural Core", "PROPRIETARY", "Three-point extension header boundary alignment", "zero0304", 0x0304, "triple", listOf(400), coalesceFlight2 = true),
        BypassVector("VEC-11", "Micro-Fragment Header (5-16B)", "FRAGMENT", "TLS Hello micro-slicing (5-16B, 2-3ms interval)", "none", 0x0303, "none", coalesceFlight2 = false, fragSliceMin = 5, fragSliceMax = 16, fragDelayMinMs = 2, fragDelayMaxMs = 3, fragFlights = 1),
        BypassVector("VEC-12", "Window-5B Multi-Flight (1-3)", "FRAGMENT", "5-byte fixed header window exhaustion across flights 1-3", "none", 0x0303, "none", coalesceFlight2 = false, fragSliceMin = 5, fragSliceMax = 5, fragDelayMinMs = 12, fragDelayMaxMs = 20, fragFlights = 3),
        BypassVector("VEC-13", "Rapid TLS Fragment (12-28B)", "FRAGMENT", "Low-latency TLS Hello slicing (12-28B, 1-2ms interval)", "zero0304", 0x0304, "none", coalesceFlight2 = true, fragSliceMin = 12, fragSliceMax = 28, fragDelayMinMs = 1, fragDelayMaxMs = 2, fragFlights = 1),
        BypassVector("VEC-14", "Deep Frame Fragment (24-64B)", "FRAGMENT", "Medium-chunk multi-flight TLS fragmentation (flights 1-2)", "none", 0x0304, "none", coalesceFlight2 = false, fragSliceMin = 24, fragSliceMax = 64, fragDelayMinMs = 3, fragDelayMaxMs = 6, fragFlights = 2),
        BypassVector("VEC-15", "Window-Boundary 512", "PROPRIETARY", "DPI 512-byte inspection buffer edge cut", "zero0304", 0x0304, "sni_tag", listOf(512), coalesceFlight2 = true),
        BypassVector("VEC-16", "Quad-Preamble Burst", "COALESCE", "4x mixed-version empty records with single-burst flush", "4xzero", 0x0304, "none", listOf(400), coalesceFlight2 = true),
        BypassVector("VEC-17", "Aligned Record Relay", "COALESCE", "Multi-frame record boundary alignment over single buffer flush", outerVersion = 0x0303, recordEnvelope = "sni_dot_3rec", uplinkMssClamp = 1380, coalesceFlight2 = false),
        BypassVector("VEC-18", "Adaptive Core Delta", "PROPRIETARY", "Early header pointer alignment with trailing segment split", outerVersion = 0x0304, urgentMode = "cipher_pivot", tailAnchorBytes = 36, uplinkMssClamp = 1360, coalesceFlight2 = false),
        BypassVector("VEC-19", "Stream Window Balance", "PROPRIETARY", "Dual-frame handshake alignment with outbound stream pacing", outerVersion = 0x0303, recordEnvelope = "sni_mid_2rec", uplinkOobShield = true, uplinkMssClamp = 1360, coalesceFlight2 = false),
        BypassVector("VEC-20", "Progressive Frame Sync", "COALESCE", "Stepped multi-record frame segmentation with tail pacing", outerVersion = 0x0303, recordEnvelope = "fibonacci_7rec", uplinkMssClamp = 1380, coalesceFlight2 = false),
        BypassVector("VEC-21", "Adaptive Core Omega", "PROPRIETARY", "Composite header boundary shift with forward window cut", outerVersion = 0x0303, hybridMode = "phantom_seam_oob", uplinkMssClamp = 1380, coalesceFlight2 = false),
        BypassVector("VEC-22", "Dual-Window Stream Core", "PROPRIETARY", "Segmented header cell alignment with secondary window cut", outerVersion = 0x0304, hybridMode = "sni_microcell_pincer", uplinkMssClamp = 1360, coalesceFlight2 = false),
        BypassVector("VEC-23", "Interleaved Record Sync", "COALESCE", "Alternating record header framing with forward segment split", outerVersion = 0x0301, hybridMode = "chameleon_interleave", uplinkMssClamp = 1380, coalesceFlight2 = false),
        BypassVector("VEC-27", "Regional PMTU Guard (1180B)", "COALESCE", "RFC 4-record framing + strict <=1180B segment ceiling to defeat provincial PMTU blackholes", outerVersion = 0x0303, recordEnvelope = "rfc_dot_keyshare_4rec", uplinkMssClamp = 1180, hybridMode = "regional_pmtu_1180", coalesceFlight2 = false),
        BypassVector("VEC-28", "Anti-16KB Flow-Stall", "PROPRIETARY", "Flights 1-6 asymmetric 0x17 slicing + 920B sustained segment pacing against regional 16KB flow drops", preamble = "2xzero", outerVersion = 0x0304, fragFlights = 6, uplinkMssClamp = 920, hybridMode = "anti_16kb_flow_stall", coalesceFlight2 = true),
        BypassVector("VEC-24", "Record-Boundary CWND Pacer", "COALESCE", "RFC 4-record dot/KeyShare framing with Token-Bucket CWND upload pacing", outerVersion = 0x0303, recordEnvelope = "rfc_dot_keyshare_4rec", uplinkMssClamp = 980, hybridMode = "cwnd_token_bucket", coalesceFlight2 = false),
        BypassVector("VEC-25", "Multi-Flight Asymmetric Desync", "PROPRIETARY", "Flights 1-4 asymmetric 0x17 frame slicing with 4MB RX / 96KB TX anti-stall buffer", preamble = "2xzero", outerVersion = 0x0304, fragFlights = 4, uplinkMssClamp = 1160, hybridMode = "multiflight_asymmetric_0x17", coalesceFlight2 = true),
        BypassVector("VEC-26", "Fast-Path Offload Bypass", "PROPRIETARY", "NIC TSO/LSO offload bypass on handshake + Zero-Copy Bulk relay after 16KB", outerVersion = 0x0303, fragFlights = 3, uplinkMssClamp = 1240, hybridMode = "fastpath_nic_offload_bypass", coalesceFlight2 = false),
        BypassVector("VEC-00", "Direct Tunnel Passthrough", "DIRECT", "Zero-mutation kernel relay for domestic tunnels and encrypted streams", "none", 0x0303, "none", emptyList(), coalesceFlight2 = false)
    )

    private val byId = VECTOR_REGISTRY.associateBy { it.vectorId }

    fun findVector(vectorId: String): BypassVector {
        val norm = vectorId.trim().uppercase()
        return byId[norm] ?: byId["VEC-27"] ?: VECTOR_REGISTRY.first()
    }

    fun orderedVectors(engineMode: String = "auto_hybrid"): List<BypassVector> {
        val rankMap = AUTOPILOT_PRIORITY_IDS.withIndex().associate { it.value to it.index }
        val pool = when (engineMode.trim().lowercase()) {
            "fragment_only" -> VECTOR_REGISTRY.filter { it.family in setOf("FRAGMENT", "COALESCE", "DIRECT") }
            "proprietary_only" -> VECTOR_REGISTRY.filter { it.family in setOf("PROPRIETARY", "COALESCE", "DIRECT") }
            else -> VECTOR_REGISTRY
        }
        return pool.sortedBy { rankMap[it.vectorId] ?: 999 }
    }

    /**
     * Strict V2Ray-only policy:
     * Alan-RIP-Dpi VEC methods MUST ONLY run on V2Ray/Xray URI profiles
     * (VLESS, VMess, Trojan over TCP/WS/HTTPUpgrade/XHTTP/gRPC).
     * NEVER runs on WARP/WireGuard, AmneziaWG, MASQUE, Psiphon, Tor, Aether,
     * Hysteria2, TUIC, Shadowsocks, SOCKS, HTTP, or raw JSON documents.
     */
    fun isV2RayVecEligible(profile: ProfileConfig): Boolean {
        if (profile.preferredEngine != EngineType.XRAY) return false
        if (profile.kind != ProfileKind.STANDARD_PROXY) return false
        if (profile.wireGuard != null || profile.amneziaWg != null ||
            profile.masqueConfig != null || profile.tor != null || profile.aether != null
        ) return false
        val raw = profile.rawConfig.trim()
        if (raw.startsWith("{")) return false
        val lower = raw.lowercase()
        val isV2RayUri = lower.startsWith("vless://") ||
            lower.startsWith("vmess://") ||
            lower.startsWith("trojan://")
        if (!isV2RayUri) return false
        // Exclude UDP-only Xray transports (kcp/quic) where TCP TLS mutator does not apply.
        if (lower.contains("type=kcp") || lower.contains("type=quic")) return false
        return true
    }

    /**
     * Recommended vector sequence for a specific V2Ray profile (mirrors autopilot.py _build_vector_plan).
     */
    fun buildVectorPlan(profile: ProfileConfig, engineMode: String = "auto_hybrid", preferredVectorId: String = ""): List<BypassVector> {
        if (!isV2RayVecEligible(profile)) return listOf(findVector("VEC-00"))
        val lower = profile.rawConfig.trim().lowercase()
        val direct = findVector("VEC-00")
        val base = orderedVectors(engineMode).filter { it.family != "DIRECT" }
        if (preferredVectorId.isNotBlank() && preferredVectorId.uppercase() != "AUTO") {
            return listOf(findVector(preferredVectorId))
        }
        if (lower.contains("security=reality")) {
            val subset = base.filter { it.family in setOf("COALESCE", "FRAGMENT") }.take(4)
            return listOf(findVector("VEC-27"), findVector("VEC-24")) + subset + listOf(direct)
        }
        if (lower.contains("security=none") || lower.contains("headertype=http")) {
            return listOf(direct) + base
        }
        return base + listOf(direct)
    }
}
