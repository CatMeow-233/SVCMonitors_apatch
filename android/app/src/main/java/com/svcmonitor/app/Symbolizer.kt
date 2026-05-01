package com.svcmonitor.app

import org.json.JSONArray
import org.json.JSONObject

private data class CachedMaps(val regions: List<MapRegion>, val tsMs: Long)

data class SymbolizedAddress(
    val raw: Long,
    val resolved: String,
    val module: String,
    val offset: Long
)

object Symbolizer {
    private val mapsCache = java.util.concurrent.ConcurrentHashMap<Int, CachedMaps>()
    private const val MAPS_CACHE_TTL_MS = 120_000L

    suspend fun resolveEventAddress(evt: StatusParser.SvcEvent, addr: Long): SymbolizedAddress {
        if (addr == 0L) return SymbolizedAddress(addr, "", "", 0L)
        val byTgid = resolveAddress(evt.tgid, addr)
        val resolved = if (byTgid.resolved.isNotEmpty() || evt.pid == evt.tgid) {
            byTgid
        } else {
            resolveAddress(evt.pid, addr)
        }
        return resolved
    }

    suspend fun formatEventAddrSoOffset(evt: StatusParser.SvcEvent, addr: Long): String {
        val abs = "0x${java.lang.Long.toHexString(addr)}"
        val so = resolveEventAddress(evt, addr).resolved
        return if (so.isNotEmpty()) "$so ($abs)" else "$abs (unmapped)"
    }

    fun addressJson(sym: SymbolizedAddress): JSONObject {
        return JSONObject().apply {
            put("raw", sym.raw)
            put("raw_hex", "0x${java.lang.Long.toHexString(sym.raw)}")
            put("so_offset", sym.resolved)
            put("module", sym.module)
            put("offset", sym.offset)
            put("offset_hex", if (sym.offset != 0L) "0x${java.lang.Long.toHexString(sym.offset)}" else "")
        }
    }

    private suspend fun resolveAddress(pid: Int, addr: Long): SymbolizedAddress {
        if (pid <= 0 || addr == 0L) return SymbolizedAddress(addr, "", "", 0L)
        val now = System.currentTimeMillis()
        val cached = mapsCache[pid]
        val regions = if (cached != null && now - cached.tsMs <= MAPS_CACHE_TTL_MS) {
            cached.regions
        } else {
            val maps = KpmBridge.readProcMaps(pid)
            if (maps.isBlank()) cached?.regions ?: return SymbolizedAddress(addr, "", "", 0L) else parseMapsRegions(maps).also {
                mapsCache[pid] = CachedMaps(it, now)
            }
        }
        for (candidate in addressResolveCandidates(addr)) {
            val r = findMapRegion(regions, candidate) ?: continue
            val fileOffset = (candidate - r.start) + r.mapOffset
            if (r.path.isBlank() || r.path.startsWith("[")) {
                val startHex = java.lang.Long.toHexString(r.start)
                val endHex = java.lang.Long.toHexString(r.end)
                val sizeKb = ((r.end - r.start) / 1024L).coerceAtLeast(0L)
                val prot = r.perms.take(3)
                val module = if (r.path.isBlank()) "[anon:$startHex-$endHex]" else r.path
                val resolved = "$module+0x${java.lang.Long.toHexString(fileOffset)}(size=${sizeKb}KB,prot=$prot)"
                return SymbolizedAddress(addr, resolved, module, fileOffset)
            }
            val module = r.path.substringAfterLast('/')
            return SymbolizedAddress(addr, "$module+0x${java.lang.Long.toHexString(fileOffset)}", module, fileOffset)
        }
        return SymbolizedAddress(addr, "", "", 0L)
    }

    private fun addressResolveCandidates(addr: Long): List<Long> {
        val masks = longArrayOf(-2L, 0x00FFFFFFFFFFFFFFL, 0x0000FFFFFFFFFFFFL, 0x0000007FFFFFFFFFL, 0x0000003FFFFFFFFFL)
        val out = ArrayList<Long>(masks.size)
        for (mask in masks) {
            val v = addr and mask
            if (v > 0L && !out.contains(v)) out.add(v)
        }
        return out
    }
}

fun symbolizedEventJsonObject(
    e: StatusParser.SvcEvent,
    pc: SymbolizedAddress,
    caller: SymbolizedAddress,
    cloneFn: SymbolizedAddress?,
    bt: List<SymbolizedAddress>,
    fpChain: String?
): JSONObject {
    return eventToJsonObject(e, fpChain).apply {
        put("pc_symbol", Symbolizer.addressJson(pc))
        put("caller_symbol", Symbolizer.addressJson(caller))
        if (cloneFn != null) put("clone_fn_symbol", Symbolizer.addressJson(cloneFn))
        put("bt_symbols", JSONArray().apply { bt.forEach { put(Symbolizer.addressJson(it)) } })
    }
}
