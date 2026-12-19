package com.youfeng.pabox.gamepatch

/** Command values and units shared with game_touch_wire.h. */
object GameTouchProtocol {
    const val AVATAR_NONE = 0
    const val AVATAR_ESCAPE = 1
    const val AVATAR_WARDEN = 2
    const val TOUCH_ZOOM_LOG_UNITS = 1 shl 20
    const val TOUCH_PAN_SUBPIXELS = 256
    const val PLACE_TAP = 1
    const val PLACE_CONFIRM = 2
    const val PLACE_CANCEL = 3
    const val HIDE_PREVIEW = 5
    const val MAP_DEFAULT = 1
    const val MAP_ROUTES = 2
    const val MAP_MANAGEMENT = 3
    const val CANCEL_JOBS = 7
    const val CLEAR_UNITS = 8
    const val EXIT_BUILD = 9
    const val CLEAR_ROOMS = 10
    const val TOGGLE_STAFF_MULTI = 11
    const val PLACE_ARMED = 1
    const val PLACE_PREVIEW = 2
    const val PLACE_CAN_CONFIRM = 4
    const val PLACE_TOOLBAR = 8
    internal const val ROTATION_AVAILABLE = 16
    internal const val ROTATION_READY = 32
    const val PLACE_AREA_PREVIEW = 64
    const val PLACE_AREA_REMOVAL = 128
    const val DRAG_BUILD = 1
    const val DRAG_CAMERA = 2
    const val DRAG_ESCAPE = 4
    const val MENU_FLING = 8
    const val TOUCH_STOP = 16
    const val CANCEL_DRAG = 32
    const val DRAG_HELD = 64
}
