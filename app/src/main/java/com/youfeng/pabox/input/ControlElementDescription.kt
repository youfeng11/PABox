package com.youfeng.pabox.input

/**
 * Serializable snapshot of an on-screen control. Coordinates are relative to the overlay, so a
 * saved layout works at different resolutions. Gson uses the field names and defaults below.
 */
class ControlElementDescription {
    @JvmField var type: String? = null
    @JvmField var shape: String? = "CIRCLE"
    @JvmField var centerXRelative = 0f
    @JvmField var centerYRelative = 0f
    @JvmField var scale = 1f
    @JvmField var alpha = 180
    @JvmField var text: String? = null
    @JvmField var icon: String? = null

    /** A button uses the first binding. A WASD stick stores up, right, down and left in order. */
    @JvmField var bindings: Array<String?>? = emptyArray()
    @JvmField var isToggle = false
    @JvmField var sensitivity = 2f
    @JvmField var floating = false
    @JvmField var sprint = false
    @JvmField var repeat = false

    companion object {
        @JvmStatic
        fun button(text: String?, binding: Binding, shape: String?, xRel: Float, yRel: Float) =
            ControlElementDescription().apply {
                type = "BUTTON"
                this.shape = shape
                this.text = text
                bindings = arrayOf(binding.name)
                centerXRelative = xRel
                centerYRelative = yRel
            }

        @JvmStatic
        fun mouseStick(xRel: Float, yRel: Float) = ControlElementDescription().apply {
            type = "MOUSE_STICK"
            centerXRelative = xRel
            centerYRelative = yRel
        }

        @JvmStatic
        fun wasdStick(
            up: Binding, right: Binding, down: Binding, left: Binding, xRel: Float, yRel: Float
        ) = ControlElementDescription().apply {
            type = "WASD_STICK"
            bindings = arrayOf(up.name, right.name, down.name, left.name)
            centerXRelative = xRel
            centerYRelative = yRel
        }
    }
}
