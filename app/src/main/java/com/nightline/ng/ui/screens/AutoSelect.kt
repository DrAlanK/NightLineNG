package com.nightline.ng.ui.screens

import com.nightline.ng.engines.api.label
import com.nightline.ng.data.network.AutoSelectPolicy
import com.nightline.ng.data.network.NodeAnalyzer
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.api.ProfileConfig
import com.nightline.ng.engines.manager.MultiCoreEngineManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

internal data class AutoSelectOutcome(
    val selectedName: String? = null,
    val delayMs: Int? = null,
    val tested: Int = 0,
    val skipped: Int = 0,
    val succeeded: Int = 0,
    val cancelled: Boolean = false,
    val noPorts: Boolean = false
)

/**
 * One user-asked sweep over every profile that can honestly be tested, then
 * the strict lowest real delay is stored as the selection.
 *
 * The probe is the existing one: a separate core per node on its own
 * loopback ports and an exact HTTP 204 through it, never a TCP ping and
 * never a stored number. Raw JSON (its own inbound port), AmneziaWG,
 * Tor, Aether and chained profiles are skipped and counted - the test path
 * strips a chain, so testing one would measure a different node than the
 * one that would run. Chunks of six with three cores at once keep a large
 * subscription from starting hundreds of processes, and cancellation is
 * honoured between chunks; results already measured stay recorded, but a
 * cancelled sweep changes no selection.
 */
internal suspend fun runAutoSelect(
    store: NightLineStore,
    engineManager: MultiCoreEngineManager,
    profiles: List<ProfileConfig>,
    shouldCancel: () -> Boolean,
    onProgress: (done: Int, total: Int) -> Unit
): AutoSelectOutcome {
    val candidates = profiles.filter { !isUntestableRawJson(it) && it.chainProfileId == null }
    val skipped = profiles.size - candidates.size
    if (candidates.isEmpty()) return AutoSelectOutcome(skipped = skipped)

    val options = store.settings.value.toRuntimeOptions()
    val results = mutableMapOf<String, Int>()
    val done = AtomicInteger(0)
    onProgress(0, candidates.size)

    for (chunk in candidates.chunked(6)) {
        if (shouldCancel()) {
            return AutoSelectOutcome(
                tested = results.size,
                skipped = skipped,
                succeeded = results.values.count { it > 0 },
                cancelled = true
            )
        }
        val base = withContext(Dispatchers.IO) {
            findFreeTestPortBlock(chunk.size, store.settings.value.socksPort)
        } ?: return AutoSelectOutcome(
            tested = results.size,
            skipped = skipped,
            succeeded = results.values.count { it > 0 },
            noPorts = true
        )
        val chunkResults = engineManager.testProfiles(
            profiles = chunk,
            options = options,
            firstPort = base,
            concurrency = 3,
            probe = { _, port -> NodeAnalyzer.measureRealHttp204Delay(port, options.realDelayUrl) },
            onResult = { profile, ms ->
                store.recordTestResult(profile.id, ms)
                onProgress(done.incrementAndGet(), candidates.size)
            }
        )
        results.putAll(chunkResults)
    }
    if (shouldCancel()) {
        return AutoSelectOutcome(
            tested = results.size,
            skipped = skipped,
            succeeded = results.values.count { it > 0 },
            cancelled = true
        )
    }

    // A profile deleted while the sweep ran cannot be selected.
    val stillThere = candidates.filter { candidate ->
        store.profiles.value.any { it.id == candidate.id }
    }
    val winner = AutoSelectPolicy.winner(stillThere, results)
        ?: return AutoSelectOutcome(
            tested = results.size,
            skipped = skipped,
            succeeded = results.values.count { it > 0 }
        )
    store.selectProfile(winner.id)
    if (store.selectedProfileId.value != winner.id) {
        return AutoSelectOutcome(
            tested = results.size,
            skipped = skipped,
            succeeded = results.values.count { it > 0 }
        )
    }
    return AutoSelectOutcome(
        selectedName = store.profiles.value.find { it.id == winner.id }?.label ?: winner.label,
        delayMs = results[winner.id],
        tested = results.size,
        skipped = skipped,
        succeeded = results.values.count { it > 0 }
    )
}
