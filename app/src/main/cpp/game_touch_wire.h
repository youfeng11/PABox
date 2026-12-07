#ifndef PABOX_GAME_TOUCH_WIRE_H
#define PABOX_GAME_TOUCH_WIRE_H

#include <stddef.h>
#include <stdint.h>

enum {
    PABOX_ZOOM_LOG_UNITS = 1 << 20,
    PABOX_PAN_SUBPIXELS = 256,
    PABOX_PLACE_TAP = 1,
    PABOX_PLACE_CONFIRM = 2,
    PABOX_PLACE_CANCEL = 3,
    PABOX_PLACE_ARMED = 1,
    PABOX_PLACE_PREVIEW = 2,
    PABOX_PLACE_CAN_CONFIRM = 4,
    PABOX_PLACE_TOOLBAR = 8,
    PABOX_ROTATE_AVAILABLE = 16,
    PABOX_ROTATE_READY = 32,
};

/* The pending fields accumulate touch motion until the next SDL frame.
 * Zoom packs a log-scale delta and focal point, pan packs two signed offsets. */
typedef struct {
    uint8_t character_mode;
    uint8_t zoom_ready;
    uint8_t pan_ready;
    uint8_t placement_status;
    uint8_t padding[4];
    uint64_t pending_zoom;
    uint64_t pending_pan;
    uint64_t pending_placement;
} GameTouchState;

_Static_assert(sizeof(GameTouchState) == 32, "Unexpected game touch state size");
_Static_assert(offsetof(GameTouchState, pending_zoom) == 8, "Unaligned zoom command");
_Static_assert(offsetof(GameTouchState, pending_pan) == 16, "Unaligned pan command");

_Static_assert(offsetof(GameTouchState, pending_placement) == 24, "Unaligned placement command");

#endif
