package com.vanipy.bidik

/**
 * Which camera output size the 20-second clip uses.
 *
 * The camera reports its sizes in the sensor's own orientation, so a
 * portrait picture arrives as a landscape pair: 1280x720 is a 720x1280
 * portrait frame. The same size feeds the preview surface and the
 * recorder, because one stream size is the combination every phone
 * accepts and it keeps the preview showing exactly what is recorded.
 *
 * Pure arithmetic, no camera: the phone's own list is passed in, so the
 * choice can be checked without a device.
 */
object CameraSizes {

    class Size(val width: Int, val height: Int) {
        val short: Int get() = minOf(width, height)
        val long: Int get() = maxOf(width, height)
        override fun toString(): String = "${width}x${height}"
    }

    /**
     * Target short side. 720p is plenty for a 20-second talking clip and
     * keeps the file small and the encoder quick on a mid-range phone.
     */
    const val TARGET_SHORT = 720

    /** The size closest to 720p in 16:9, or null when the phone lists none. */
    fun choose(sizes: List<Size>): Size? {
        if (sizes.isEmpty()) return null
        val wide = sizes.filter { it.long * 9 == it.short * 16 }
        val pool = if (wide.isNotEmpty()) wide else sizes
        return pool.minWithOrNull(
            compareBy({ Math.abs(it.short - TARGET_SHORT) }, { it.long })
        )
    }
}
