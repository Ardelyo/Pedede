package id.pedede.core.organize

import id.pedede.core.model.MediaItem
import id.pedede.core.model.MediaType

object DHash {
    /** 72 grey values (9 wide × 8 high, row by row); bit = 1 when the left pixel is brighter than the right. */
    fun fromGray9x8(gray: IntArray): Long {
        require(gray.size == 72) { "need 72 values, got ${gray.size}" }
        var h = 0L
        for (row in 0 until 8) for (col in 0 until 8) {
            h = (h shl 1) or (if (gray[row * 9 + col] > gray[row * 9 + col + 1]) 1L else 0L)
        }
        return h
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}

/** Near-duplicate / burst grouping (docs/04 §3.5): chained comparison with the group's last member. */
object BurstGrouper {
    /** itemId -> burst group id (id of the group's first item). Singletons are omitted. */
    fun group(items: List<MediaItem>, maxHamming: Int = 6, maxDeltaMs: Long = 10_000): Map<Long, Long> {
        val cands = items.filter { it.type == MediaType.IMAGE && it.dHash != null }
            .sortedWith(compareBy({ it.takenAtUtcMs }, { it.id }))
        val out = LinkedHashMap<Long, Long>()
        var group = mutableListOf<MediaItem>()
        fun flush() { if (group.size > 1) group.forEach { out[it.id] = group.first().id } }
        for (it in cands) {
            val last = group.lastOrNull()
            if (last != null && it.takenAtUtcMs - last.takenAtUtcMs <= maxDeltaMs &&
                DHash.hamming(it.dHash!!, last.dHash!!) <= maxHamming
            ) { group.add(it); continue }
            flush()
            group = mutableListOf(it)
        }
        flush()
        return out
    }
}
