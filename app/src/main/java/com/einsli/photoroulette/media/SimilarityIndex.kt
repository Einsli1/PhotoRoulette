package com.einsli.photoroulette.media

import kotlin.math.abs

/** An 8×8 colour grid, plus a brightness-independent layout key for candidate lookup. */
internal class Signature(private val pixels: IntArray, private val aspect: Float) {
    private fun luma(rgb: Int) =
        (77 * (rgb shr 16 and 255) + 150 * (rgb shr 8 and 255) + 29 * (rgb and 255)) shr 8

    private val mean = pixels.sumOf { luma(it) } / 64
    val layout = pixels.foldIndexed(0L) { i, bits, pixel ->
        if (luma(pixel) > mean) bits or (1L shl i) else bits
    }
    private val detail = pixels.sumOf { abs(luma(it) - mean) } / 64

    fun matches(other: Signature): Boolean {
        if (abs(aspect / other.aspect - 1f) > 0.08f) return false
        val exposure = mean - other.mean
        if (abs(exposure) > 32) return false
        val lowDetail = minOf(detail, other.detail) < 8
        if (!lowDetail && (layout xor other.layout).countOneBits() > 12) return false

        // Flat pictures often share a layout key. Require near-identical colours there.
        var error = 0
        val tolerance = if (lowDetail) 2 else 17
        for (i in pixels.indices) {
            val a = pixels[i]
            val b = other.pixels[i]
            for (shift in 0..16 step 8) {
                val delta = (a shr shift and 255) - (b shr shift and 255)
                error += abs(delta - if (lowDetail) 0 else exposure)
            }
            if (error > tolerance * 64 * 3) return false
        }
        return true
    }
}

/**
 * Compare recent shots and candidates sharing a 16-bit band, even across dates.
 * Bound common buckets (e.g. screenshots). Always compare to a fixed first photo
 * so a chain of small changes cannot merge dissimilar endpoints.
 */
internal class SimilarityIndex<T> {
    private class Group<T>(val signature: Signature, first: T) {
        val members = mutableListOf(first)
    }

    private val recent = ArrayDeque<Group<T>>()
    private val bands = mutableMapOf<Int, ArrayDeque<Group<T>>>()
    private val matches = mutableListOf<Group<T>>()
    val count get() = matches.size
    fun results(): List<List<T>> = matches.map { it.members.toList() }

    fun add(item: T, signature: Signature) {
        val keys = IntArray(4) { i ->
            (i shl 16) or ((signature.layout ushr (16 * i)).toInt() and 0xffff)
        }
        val candidates = LinkedHashSet(recent)
        for (key in keys) bands[key]?.let { candidates.addAll(it) }
        val match = candidates.firstOrNull { it.members.size < 100 && it.signature.matches(signature) }
        if (match != null) {
            if (match.members.size == 1) matches.add(match)
            match.members.add(item)
            return
        }
        val group = Group(signature, item)
        recent.addFirst(group)
        if (recent.size > 20) recent.removeLast()
        for (key in keys) {
            val bucket = bands.getOrPut(key) { ArrayDeque() }
            bucket.addFirst(group)
            if (bucket.size > 8) bucket.removeLast()
        }
    }
}

/** Average 4×4 blocks instead of sampling only the centre of each cell. */
internal fun averageCells(pixels: IntArray) = IntArray(64) { cell ->
    val offset = (cell / 8) * 4 * 32 + (cell % 8) * 4
    var r = 0
    var g = 0
    var b = 0
    for (y in 0..3) for (x in 0..3) {
        val rgb = pixels[offset + y * 32 + x]
        r += rgb shr 16 and 255
        g += rgb shr 8 and 255
        b += rgb and 255
    }
    (r / 16 shl 16) or (g / 16 shl 8) or (b / 16)
}
