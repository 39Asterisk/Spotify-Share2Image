package app.share2image.core

import kotlin.math.abs

/** 在共享层按相同规则计算候选色，避免两个平台各用一套调色算法。 */
object Palette {
    // 每个颜色通道保留 5 位，因此最多有 32 × 32 × 32 个颜色桶。
    private const val BITS = 5
    private const val STEPS = 1 shl BITS
    private const val MAX_COLORS = 6
    private const val SAMPLE_STEP = 10
    private const val MIN_ALPHA = 125
    private const val TARGET_LUMA = 57_000

    /**
     * 输入最长边不超过 512 像素的缩略图，像素按行排列，格式为非预乘 ARGB。
     * 返回最多六个不透明颜色。第一项是自动推荐色，其余留给用户选择。
     */
    fun extract(argb: IntArray): List<Int> {
        require(argb.isNotEmpty() && argb.size <= 512 * 512) { TextKey.THUMBNAIL_INVALID.id }
        val histogram = IntArray(STEPS * STEPS * STEPS)
        val sums = IntArray(3)
        var visible = 0
        var first = 0
        var solid = true

        for (i in argb.indices) {
            val pixel = argb[i]
            if ((pixel ushr 24) < MIN_ALPHA) continue
            val r = pixel ushr 16 and 255
            val g = pixel ushr 8 and 255
            val b = pixel and 255
            val color = opaque(r, g, b)
            if (visible == 0) first = color
            if (color != first) solid = false
            visible++
            sums[0] += r
            sums[1] += g
            sums[2] += b

            // 采样和过滤近白色只影响聚类，不能丢掉纯白专辑本身的颜色。
            if (i % SAMPLE_STEP != 0 || (r > 250 && g > 250 && b > 250)) continue
            val bucket = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            histogram[bucket]++
        }
        require(visible > 0) { TextKey.NO_PIXELS.id }
        if (solid) return listOf(first)
        val occupied = histogram.indices.filter { histogram[it] > 0 }
        if (occupied.isEmpty()) {
            // 极浅色封面可能没有样本。此时改用所有可见像素的均值，避免出现空色板。
            val average = sums.map { (it + visible / 2) / visible }
            return listOf(opaque(average[0], average[1], average[2]))
        }
        return quantize(occupied, histogram).distinct().sortedBy { distanceToTarget(it) }
    }

    /**
     * 多张封面拼成的歌单有时会把近黑色排在首位，和列表底部几乎融为一体。
     * 这种情况下从候选色中选取有色相的中间色，降低亮度作为推荐色。纯色、单曲和专辑保持原样。
     */
    fun forResource(link: SpotifyLink, colors: List<Int>): List<Int> {
        if (link !is SpotifyLink.Playlist || colors.size < 3 || luma(colors.first()) >= 32_000) return colors
        val mid = colors.filter { color ->
            val r = color ushr 16 and 255
            val g = color ushr 8 and 255
            val b = color and 255
            luma(color) in 80_000..180_000 && maxOf(r, g, b) - minOf(r, g, b) >= 24
        }.minByOrNull { abs(luma(it) - 128_000) } ?: return colors
        val offset = luma(mid) / 1000 - 48
        val recommended = opaque(
            ((mid ushr 16 and 255) - offset).coerceAtLeast(0),
            ((mid ushr 8 and 255) - offset).coerceAtLeast(0),
            ((mid and 255) - offset).coerceAtLeast(0)
        )
        return (listOf(recommended) + colors).distinct().take(MAX_COLORS)
    }

    /** 先按像素数量细分主要颜色，最后再照顾跨度较大的颜色区域，保留封面的层次。 */
    private fun quantize(buckets: List<Int>, histogram: IntArray): List<Int> {
        val minimum = IntArray(3) { axis -> buckets.minOf { channel(it, axis) } }
        val maximum = IntArray(3) { axis -> buckets.maxOf { channel(it, axis) } }
        val boxes = mutableListOf(Box(buckets, minimum, maximum, histogram))
        while (boxes.size < MAX_COLORS) {
            val splitByPopulation = boxes.size < MAX_COLORS - 1
            val box = boxes.filter { it.buckets.size > 1 }
                .maxByOrNull { if (splitByPopulation) it.count.toLong() else it.weight } ?: break
            boxes.remove(box)
            boxes.addAll(box.split())
        }
        return boxes.sortedByDescending { it.weight }.map { it.average() }
    }

    /** 一个颜色盒子只存自己拥有的非空颜色桶。上下界保存分割位置，方便计算覆盖体积。 */
    private class Box(
        val buckets: List<Int>,
        private val low: IntArray,
        private val high: IntArray,
        private val histogram: IntArray
    ) {
        val count = buckets.sumOf { histogram[it] }
        val weight = low.indices.fold(count.toLong()) { total, axis ->
            total * (high[axis] - low[axis] + 1)
        }

        /** 沿跨度最大的非单色通道分割。找不到可拆分点时跳过该通道，避免产生空盒子。 */
        fun split(): List<Box> {
            val axes = low.indices.sortedByDescending { high[it] - low[it] }
            for (axis in axes) {
                val frequencies = IntArray(STEPS)
                for (bucket in buckets) frequencies[channel(bucket, axis)] += histogram[bucket]
                val start = frequencies.indexOfFirst { it > 0 }
                val end = frequencies.indexOfLast { it > 0 }
                if (start == end) continue
                val point = boundary(frequencies, axis).coerceIn(start, end - 1)
                val (left, right) = buckets.partition { channel(it, axis) <= point }
                val leftHigh = high.copyOf().also { it[axis] = point }
                val rightLow = low.copyOf().also { it[axis] = point + 1 }
                return listOf(Box(left, low, leftHigh, histogram), Box(right, rightLow, high, histogram))
            }
            error("不同的颜色桶必须至少在一个通道上有差异。")
        }

        /** 从像素数量的中位点向较宽的一侧移动，避免分割线过度挤在单一主色附近。 */
        private fun boundary(frequencies: IntArray, axis: Int): Int {
            var total = 0
            val median = frequencies.indices.first {
                total += frequencies[it]
                total > count / 2
            }
            val left = median - low[axis]
            val right = high[axis] - median
            return if (left <= right) median + right / 2 else median - 1 - (left + 1) / 2
        }

        /** 每个颜色桶用中心点代表原色，再按其像素数量计算加权平均。 */
        fun average(): Int {
            val rgb = IntArray(3) { axis ->
                buckets.sumOf { (channel(it, axis) * 8 + 4) * histogram[it] } / count
            }
            return opaque(rgb[0], rgb[1], rgb[2])
        }
    }

    /** 从颜色桶编号取出红、绿、蓝中的一个 5 位通道。 */
    private fun channel(bucket: Int, axis: Int): Int = bucket ushr ((2 - axis) * BITS) and (STEPS - 1)

    /** 三个 8 位通道合成一个不透明的 ARGB 像素。 */
    private fun opaque(r: Int, g: Int, b: Int): Int = (-1 shl 24) or (r shl 16) or (g shl 8) or b

    /** 亮度放大一千倍，避免排序时过早舍入。人眼对绿色更敏感，因此绿色权重更高。 */
    private fun luma(pixel: Int): Int = 299 * (pixel ushr 16 and 255) +
        587 * (pixel ushr 8 and 255) + 114 * (pixel and 255)

    /** 按加权亮度与参考底色的差值排序，相同时沿用原顺序。 */
    private fun distanceToTarget(pixel: Int): Int = abs(luma(pixel) - TARGET_LUMA)
}
