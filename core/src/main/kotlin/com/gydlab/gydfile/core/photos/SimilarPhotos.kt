package com.gydlab.gydfile.core.photos

/** A photo's fingerprint for spotting near-identical shots (bursts, re-saved copies). */
data class PhotoPrint(val path: String, val hash: Long, val width: Int, val height: Int, val bytes: Long, val sharpness: Double)

data class SimilarSet(val photos: List<PhotoPrint>, val best: PhotoPrint)

object SimilarPhotos {
    /**
     * Difference hash from a 9×8 grayscale thumbnail (72 values, row by row): one bit per pair of
     * neighbours, so small changes in light or size keep the same hash.
     */
    fun dHash(gray9x8: IntArray): Long {
        require(gray9x8.size == 72)
        var h = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (gray9x8[y * 9 + x] > gray9x8[y * 9 + x + 1]) h = h or (1L shl bit)
            bit++
        }
        return h
    }

    fun distance(a: Long, b: Long) = java.lang.Long.bitCount(a xor b)

    /** How sharp a grayscale image is (variance of a simple edge filter); blurry shots score low. */
    fun sharpness(gray: IntArray, w: Int, h: Int): Double {
        if (w < 3 || h < 3) return 0.0
        var sum = 0.0; var sum2 = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val v = 4 * gray[y * w + x] - gray[y * w + x - 1] - gray[y * w + x + 1] - gray[(y - 1) * w + x] - gray[(y + 1) * w + x]
            sum += v; sum2 += v.toDouble() * v; n++
        }
        val mean = sum / n
        return sum2 / n - mean * mean
    }

    /** Groups photos whose hashes differ by at most [maxDistance] bits, and picks the best of each. */
    fun group(prints: List<PhotoPrint>, maxDistance: Int = 6): List<SimilarSet> {
        val left = prints.toMutableList()
        val sets = mutableListOf<SimilarSet>()
        while (left.isNotEmpty()) {
            val first = left.removeAt(0)
            val near = left.filter { distance(it.hash, first.hash) <= maxDistance }
            if (near.isNotEmpty()) {
                left.removeAll(near.toSet())
                val all = listOf(first) + near
                sets += SimilarSet(all, all.maxWith(compareBy<PhotoPrint>({ it.sharpness }, { it.width.toLong() * it.height }, { it.bytes })))
            }
        }
        return sets.sortedByDescending { s -> s.photos.sumOf { it.bytes } - s.best.bytes }
    }
}
