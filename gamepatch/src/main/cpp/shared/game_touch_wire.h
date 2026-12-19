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
    PABOX_HIDE_PREVIEW = 5,
    PABOX_MAP_DEFAULT = 1,
    PABOX_MAP_ROUTES = 2,
    PABOX_MAP_MANAGEMENT = 3,
    PABOX_CANCEL_JOBS = 7,
    PABOX_CLEAR_UNITS = 8,
    PABOX_EXIT_BUILD = 9,
    PABOX_CLEAR_ROOMS = 10,
    PABOX_TOGGLE_STAFF_MULTI = 11,
    PABOX_PLACE_ARMED = 1,
    PABOX_PLACE_PREVIEW = 2,
    PABOX_PLACE_CAN_CONFIRM = 4,
    PABOX_PLACE_TOOLBAR = 8,
    PABOX_ROTATE_AVAILABLE = 16,
    PABOX_ROTATE_READY = 32,
    PABOX_AREA_PREVIEW = 64,
    PABOX_AREA_REMOVAL = 128,
    PABOX_DRAG_BUILD = 1,
    PABOX_DRAG_CAMERA = 2,
    PABOX_DRAG_ESCAPE = 4,
    PABOX_MENU_FLING = 8,
    PABOX_TOUCH_STOP = 16,
    PABOX_CANCEL_DRAG = 32,
    PABOX_DRAG_HELD = 64,
};

typedef struct {
    uint32_t gesture;
    uint16_t x, y, end_x, end_y, flags;
    int32_t dx, dy;
} TouchDrag;

/* Zoom packs a log-scale delta and focal point. The single-producer drag queue
 * keeps each gesture's origin tied to its deltas across SDL frames. */
typedef struct {
    uint8_t character_mode;
    uint8_t zoom_ready;
    uint8_t pan_ready;
    uint8_t placement_status;
    uint8_t avatar_mode; /* 0: management, 1: escape, 2: warden. */
    uint8_t escape_ready;
    uint8_t escape_enabled;
    uint8_t staff_multiselect;
    uint64_t pending_zoom;
    uint64_t pending_placement;
    uint32_t drag_read, drag_write;
    uint64_t area_bounds;
    uint32_t area_size;
    uint8_t map_tool, room_tool_enabled;
    uint16_t selected_staff;
    TouchDrag drags[PABOX_DRAG_QUEUE_CAPACITY];
    uint64_t pending_escape, escape_feedback;
    uint32_t room_tool_label[32];
} GameTouchState;

_Static_assert(sizeof(TouchDrag) == 24, "Unexpected touch drag size");
_Static_assert(sizeof(GameTouchState) == 6336, "Unexpected game touch state size");
_Static_assert(offsetof(GameTouchState, pending_zoom) == 8, "Unaligned zoom command");
_Static_assert(offsetof(GameTouchState, pending_placement) == 16, "Unaligned placement command");
_Static_assert(offsetof(GameTouchState, map_tool) == 44, "Unexpected map tool offset");
_Static_assert(offsetof(GameTouchState, staff_multiselect) == 7, "Unexpected staff selection mode offset");
_Static_assert(offsetof(GameTouchState, selected_staff) == 46, "Unexpected staff count offset");
_Static_assert(offsetof(GameTouchState, room_tool_enabled) == 45, "Unexpected room tool flag offset");
_Static_assert(offsetof(GameTouchState, room_tool_label) == 6208, "Unexpected room label offset");
_Static_assert(offsetof(GameTouchState, drags) == 48, "Unexpected touch drag queue offset");

#endif
