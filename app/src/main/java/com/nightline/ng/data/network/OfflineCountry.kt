package com.nightline.ng.data.network

import android.content.Context
import com.nightline.ng.engines.api.ProfileConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetAddress
import kotlin.coroutines.coroutineContext

/**
 * Offline IP-to-country table, converted in CI from the DB-IP Lite country
 * CSV (CC BY 4.0; attribution is in Settings and assets/licenses).
 *
 * The format is deliberately plain so it needs no MMDB reader and nothing
 * newer than API 24: magic "NLGC", u8 version, u32 month (YYYYMM), u32 IPv4
 * count, u32 IPv6 count, then sorted non-overlapping records, all big-endian.
 * An IPv4 record is start(4) + end(4) + code(2); IPv6 is start(16) + end(16)
 * + code(2). See tools/convert_dbip_country.py, the only writer.
 *
 * This is the country of the server address in a reduced-accuracy Lite
 * database, never the exit country and never a guess from the node name.
 */
class CountryTable(private val bytes: ByteArray) {

    val month: Int
    private val v4Count: Int
    private val v6Count: Int

    init {
        require(bytes.size >= HEADER) { "country table is truncated" }
        require(String(bytes, 0, 4, Charsets.US_ASCII) == MAGIC) { "country table magic mismatch" }
        require(bytes[4].toInt() == VERSION) { "unsupported country table version" }
        month = u32(5)
        v4Count = u32(9)
        v6Count = u32(13)
        require(v4Count >= 0 && v6Count >= 0) { "country table count out of range" }
        val expected = HEADER.toLong() + v4Count.toLong() * V4_RECORD + v6Count.toLong() * V6_RECORD
        require(expected == bytes.size.toLong()) { "country table size does not match its header" }
    }

    fun lookup(address: InetAddress): String? {
        val raw = address.address ?: return null
        // An IPv4-mapped IPv6 address belongs in the IPv4 table.
        val ip = if (raw.size == 16 && isV4Mapped(raw)) raw.copyOfRange(12, 16) else raw
        return when (ip.size) {
            4 -> search(ip, HEADER, v4Count, V4_RECORD, 4)
            16 -> search(ip, HEADER + v4Count * V4_RECORD, v6Count, V6_RECORD, 16)
            else -> null
        }
    }

    /** Last record whose start is <= [ip], accepted only if [ip] <= its end. */
    private fun search(ip: ByteArray, base: Int, count: Int, record: Int, width: Int): String? {
        var low = 0
        var high = count - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (compare(bytes, base + mid * record, ip, width) <= 0) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (found < 0) return null
        val at = base + found * record
        if (compare(bytes, at + width, ip, width) < 0) return null
        val code = String(bytes, at + width * 2, 2, Charsets.US_ASCII)
        return code.takeIf { it.all { c -> c in 'A'..'Z' } && it != "ZZ" }
    }

    private fun u32(at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

    private companion object {
        const val MAGIC = "NLGC"
        const val VERSION = 1
        const val HEADER = 17
        const val V4_RECORD = 10
        const val V6_RECORD = 34

        fun isV4Mapped(raw: ByteArray): Boolean =
            (0 until 10).all { raw[it].toInt() == 0 } &&
                raw[10].toInt() == -1 && raw[11].toInt() == -1

        /** Unsigned byte order is numeric order for fixed-width addresses. */
        fun compare(table: ByteArray, at: Int, ip: ByteArray, width: Int): Int {
            for (i in 0 until width) {
                val a = table[at + i].toInt() and 0xFF
                val b = ip[i].toInt() and 0xFF
                if (a != b) return if (a < b) -1 else 1
            }
            return 0
        }
    }
}

object OfflineCountry {

    const val ASSET = "geoip/country.bin"
    const val MAX_PROFILES = 100

    data class Outcome(
        val codes: Map<String, String>,
        val month: Int,
        val unresolved: Int,
        val notInDatabase: Int
    )

    @Volatile private var cached: CountryTable? = null

    private fun load(context: Context): CountryTable {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: context.applicationContext.assets.open(ASSET).use { input ->
                CountryTable(input.readBytes())
            }.also { cached = it }
        }
    }

    /**
     * Server country for the user's own profiles, on their explicit tap.
     *
     * The database lookup itself is offline and no address is sent to a
     * geolocation service. A profile that names a hostname rather than an IP
     * literal still needs the system resolver to learn that address, which the
     * UI states; IP-literal profiles touch no network at all. Nothing is
     * probed or connected to, at most [MAX_PROFILES] profiles are resolved,
     * four at a time, and a missing or corrupt table is a failure the UI can
     * show instead of silently reporting zero countries.
     */
    suspend fun lookupProfiles(
        context: Context,
        profiles: List<ProfileConfig>
    ): Result<Outcome> = withContext(Dispatchers.IO) {
        val table = try {
            load(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return@withContext Result.failure(
                IllegalStateException("Offline country database is missing or corrupt (${error.message}).")
            )
        }
        val targets = profiles.take(MAX_PROFILES)
        val semaphore = Semaphore(4)
        // null code + true = the host did not resolve; null + false = resolved
        // but no range in the Lite database covers it.
        val results: List<Triple<String, String?, Boolean>> = coroutineScope {
            targets.map { profile ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        coroutineContext.ensureActive()
                        val host = NodeAnalyzer.extractHostPort(profile)?.first
                        val addresses = if (host.isNullOrBlank()) {
                            emptyList()
                        } else {
                            try {
                                InetAddress.getAllByName(host).toList()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                emptyList()
                            }
                        }
                        val code = addresses.firstNotNullOfOrNull { table.lookup(it) }
                        Triple(profile.id, code, addresses.isEmpty())
                    }
                }
            }.awaitAll()
        }
        Result.success(
            Outcome(
                codes = results.mapNotNull { (id, code, _) -> code?.let { id to it } }.toMap(),
                month = table.month,
                unresolved = results.count { it.second == null && it.third },
                notInDatabase = results.count { it.second == null && !it.third }
            )
        )
    }
}
