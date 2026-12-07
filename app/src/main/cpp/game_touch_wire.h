#ifndef PABOX_GAME_TOUCH_WIRE_H
#define PABOX_GAME_TOUCH_WIRE_H

#include <stddef.h>
#include <stdint.h>

enum {
    PABOX_ZOOM_LOG_UNITS = 1 << 20,
    PABOX_PAN_SUBPIXELS = 256,
    PABOX_DRAG_QUEUE_CAPACITY = 256,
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

typedef struct {
    uint32_t gesture;
    uint16_t x, y;
    int32_t dx, dy;
} TouchDrag;

/* Zoom packs a log-scale delta and focal point. The single-producer drag queue
 * keeps each gesture's origin tied to its deltas across SDL frames. */
typedef struct {
    uint8_t character_mode;
    uint8_t zoom_ready;
    uint8_t pan_ready;
    uint8_t placement_status;
    uint8_t padding[4];
    uint64_t pending_zoom;
    uint64_t pending_placement;
    uint32_t drag_read, drag_write;
    TouchDrag drags[PABOX_DRAG_QUEUE_CAPACITY];
} GameTouchState;

_Static_assert(sizeof(TouchDrag) == 16, "Unexpected touch drag size");
_Static_assert(sizeof(GameTouchState) == 4128, "Unexpected game touch state size");
_Static_assert(offsetof(GameTouchState, pending_zoom) == 8, "Unaligned zoom command");
_Static_assert(offsetof(GameTouchState, pending_placement) == 16, "Unaligned placement command");
_Static_assert(offsetof(GameTouchState, drags) == 32, "Unexpected touch drag queue offset");

#endif
