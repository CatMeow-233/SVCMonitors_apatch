package com.svcmonitor.app

data class MapRegion(
    val start: Long,
    val end: Long,
    val perms: String,
    val mapOffset: Long,
    val path: String
)

fun parseMapsRegions(maps: String): List<MapRegion> {
    val out = ArrayList<MapRegion>(256)
    val lines = maps.split('\n')
    for (line in lines) {
        if (line.isBlank()) continue
        val parts = line.trim().split(Regex("\\s+"), limit = 6)
        if (parts.size < 3) continue
        val range = parts[0]
        val perms = parts[1]
        val offStr = parts[2]
        val path = if (parts.size >= 6) parts[5] else ""
        val dash = range.indexOf('-')
        if (dash <= 0) continue
        val start = range.substring(0, dash).toLongOrNull(16) ?: continue
        val end = range.substring(dash + 1).toLongOrNull(16) ?: continue
        val offset = offStr.toLongOrNull(16) ?: 0L
        out.add(MapRegion(start = start, end = end, perms = perms, mapOffset = offset, path = path))
    }
    return out
}

fun findMapRegion(regions: List<MapRegion>, addr: Long): MapRegion? {
    var lo = 0
    var hi = regions.size - 1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val r = regions[mid]
        if (addr < r.start) hi = mid - 1
        else if (addr >= r.end) lo = mid + 1
        else return r
    }
    return null
}

fun extractHexAddrs(text: String): List<Long> {
    val re = Regex("0x[0-9a-fA-F]{6,16}")
    val seen = LinkedHashSet<Long>()
    for (m in re.findAll(text)) {
        val raw = m.value.substring(2)
        val v = raw.toLongOrNull(16) ?: continue
        if (v != 0L) seen.add(v)
        if (seen.size >= 16) break
    }
    return seen.toList()
}
