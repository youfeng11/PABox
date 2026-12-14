package com.youfeng.pabox.steam

/** Single bounding rectangle for pending XDamageNotify events on the X11 root. */
class X11Damage {
    var layoutChanged = false
        internal set
    var left = 0
        private set
    var top = 0
        private set
    private var right = 0
    private var bottom = 0
    val width get() = right - left
    val height get() = bottom - top
    val empty get() = right <= left || bottom <= top

    fun clear() {
        layoutChanged = false
        left = 0
        top = 0
        right = 0
        bottom = 0
    }

    internal fun add(event: ByteArray, maxWidth: Int, maxHeight: Int) {
        // The X11 connection uses little-endian fields. Coordinates are signed, extents unsigned.
        fun word(offset: Int) = (event[offset].toInt() and 255) or ((event[offset + 1].toInt() and 255) shl 8)
        val x = word(16).toShort().toInt()
        val y = word(18).toShort().toInt()
        val x2 = minOf(maxWidth, x + word(20))
        val y2 = minOf(maxHeight, y + word(22))
        if (x2 <= maxOf(0, x) || y2 <= maxOf(0, y)) return
        if (empty) {
            left = maxOf(0, x)
            top = maxOf(0, y)
        } else {
            left = minOf(left, maxOf(0, x))
            top = minOf(top, maxOf(0, y))
        }
        right = maxOf(right, x2)
        bottom = maxOf(bottom, y2)
    }
}
