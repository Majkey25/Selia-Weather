package cz.majkey.pocasicesko.ui

import java.util.BitSet

// One bolt per connected flash area. Use a real detected pixel even for a crescent or ring.
internal fun lightningCentres(lit: BitSet, size: Int): List<Int> {
    if (lit.isEmpty) return emptyList()
    val remaining = lit.clone() as BitSet
    val queue = IntArray(lit.cardinality())
    val centres = mutableListOf<Int>()
    var seed = remaining.nextSetBit(0)
    while (seed >= 0) {
        queue[0] = seed
        remaining.clear(seed)
        var head = 0
        var count = 1
        var sx = 0L
        var sy = 0L
        while (head < count) {
            val pixel = queue[head++]
            val x = pixel % size
            val y = pixel / size
            sx += x
            sy += y
            for (row in maxOf(y - 1, 0)..minOf(y + 1, size - 1)) {
                val last = row * size + minOf(size - 1, x + 1)
                var i = row * size + maxOf(0, x - 1)
                while (i <= last) {
                    if (remaining[i]) {
                        remaining.clear(i)
                        queue[count++] = i
                    }
                    i++
                }
            }
        }
        val cx = sx.toDouble() / count
        val cy = sy.toDouble() / count
        var centre = seed
        var best = Double.MAX_VALUE
        for (i in 0 until count) {
            val x = queue[i] % size - cx
            val y = queue[i] / size - cy
            val distance = x * x + y * y
            if (distance < best) {
                best = distance
                centre = queue[i]
            }
        }
        centres += centre
        seed = remaining.nextSetBit(seed + 1)
    }
    return centres
}
