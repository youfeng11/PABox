#include "game_placement.h"
#include "game_escape.h"

/* x86-64 Linux guest shim built by :gamepatch:buildLinuxGameTouch. */
extern void *dlsym(void *handle, const char *symbol);
extern const char *getenv(const char *name);
extern int open(const char *path, int flags, ...);
extern int close(int fd);
extern void *mmap(void *address, size_t length, int prot, int flags, int fd, long offset);
extern float expf(float value);

enum {
    OPEN_READ_WRITE = 2,
    PROTECT_READ_WRITE = 3,
    MAP_SHARED = 1,

    /* Only enabled for the SHA-256-checked The Jailhouse 1.02 Linux executable. */
    APP_CAMPAIGN = 0x190,
    APP_WORLD = 0x198,
    APP_INTERFACE = 0xca8,
    APP_CLONE_BLUEPRINTS = 0x1108,
    APP_CLONE_TRANSFORM = 0x1118,
    WORLD_ESCAPE_MODE = 0x4338,
    WORLD_WARDEN_MODE = 0x4548,
    AVATAR_MODE_ACTIVE = 0x8,
    CAMERA_X = 0x24,
    CAMERA_Y = 0x28,
    CAMERA_SCALE = 0x2c,
    CAMERA_TRACKED_OBJECT = 0xd0,
    CAMERA_TARGET_SCALE = 0x1d8,
    MENU_WHEEL_STEP = 24 * PABOX_PAN_SUBPIXELS,
};

typedef struct { float left, right, top, bottom, min_scale, max_scale; } CameraLimits;
typedef void (*SwapWindow)(void *);
typedef int (*PollEvent)(void *);
typedef _Bool (*Predicate)(const void *);
typedef void (*GetCameraLimits)(void *, CameraLimits *);
typedef void (*ClampCamera)(void *);
typedef void (*SetCameraTrack)(void *, const int32_t *);

static SwapWindow upstream_swap;
static PollEvent upstream_poll;
static Predicate camera_locked;
static Predicate block_zoom;
static ScreenToWorld screen_to_world;
static GetCameraLimits get_limits;
static ClampCamera clamp_camera;
static SetCameraTrack set_camera_track;
static unsigned char **game_app;
static GameTouchState *touch_state;
static int initialized;
static uint32_t active_drag;
typedef enum { DRAG_VIEW, DRAG_MENU, DRAG_AREA } DragRoute;
static DragRoute drag_route;
static int32_t scroll_remainder;

static void initialize(void) {
    upstream_swap = (SwapWindow)dlsym((void *)-1, "SDL_GL_SwapWindow");
    const char *path = getenv("PABOX_TOUCH_STATE");
    if (!path || !upstream_swap) return;

    game_app = (unsigned char **)dlsym(NULL, "g_app");
    if (!game_app) return;

    int fd = open(path, OPEN_READ_WRITE);
    if (fd < 0) return;
    void *mapping = mmap(NULL, sizeof(GameTouchState), PROTECT_READ_WRITE, MAP_SHARED, fd, 0);
    close(fd);
    if (mapping == (void *)-1) return;
    touch_state = mapping;

    screen_to_world = (ScreenToWorld)dlsym(NULL, "_ZN9Interface30TranslateScreenToWorldPositionEii");
    get_limits = (GetCameraLimits)dlsym(NULL, "_ZN9Interface15GetCameraLimitsER12CameraLimits");
    clamp_camera = (ClampCamera)dlsym(NULL, "_ZN9Interface18ClampCameraToWorldEv");
    block_zoom = (Predicate)dlsym(NULL, "_ZNK9Interface18ShouldBlockZoomingEv");
    camera_locked = (Predicate)dlsym(NULL, "_ZN8Campaign14IsCameraLockedEv");
    set_camera_track = (SetCameraTrack)dlsym(NULL, "_ZN9Interface14SetCameraTrackERK8ObjectId");
    initialize_placement(touch_state, screen_to_world);
    initialize_escape(touch_state, screen_to_world);
}

static _Bool avatar_active(const unsigned char *world) {
    return world && (world[WORLD_ESCAPE_MODE + AVATAR_MODE_ACTIVE] ||
                     world[WORLD_WARDEN_MODE + AVATAR_MODE_ACTIVE]);
}

static unsigned char *unlocked_app(void) {
    unsigned char *app = *game_app;
    if (!app || !*(void **)(app + APP_WORLD)) return NULL;
    void *campaign = *(void **)(app + APP_CAMPAIGN);
    return campaign && camera_locked(campaign) ? NULL : app;
}

static void apply_pan(int32_t dx, int32_t dy) {
    unsigned char *app = unlocked_app();
    if (!app || avatar_active(*(unsigned char **)(app + APP_WORLD))) return;

    unsigned char *interface = app + APP_INTERFACE;
    const float scale = *(const float *)(interface + CAMERA_SCALE);
    if (!(scale > 0.0f)) return;
    if (*(const uint64_t *)(interface + CAMERA_TRACKED_OBJECT) != UINT64_MAX) {
        const int32_t no_object[] = {-1, -1};
        set_camera_track(interface, no_object);
    }
    *(float *)(interface + CAMERA_X) -= (float)dx * scale / PABOX_PAN_SUBPIXELS;
    *(float *)(interface + CAMERA_Y) -= (float)dy * scale / PABOX_PAN_SUBPIXELS;
    clamp_camera(interface);
}

static void apply_drags(unsigned char *interface, unsigned char *world) {
    uint32_t read = __atomic_load_n(&touch_state->drag_read, __ATOMIC_RELAXED);
    const uint32_t write = __atomic_load_n(&touch_state->drag_write, __ATOMIC_ACQUIRE);
    if (read == write) return;
    while (read != write) {
        TouchDrag drag = touch_state->drags[read++ % PABOX_DRAG_QUEUE_CAPACITY];
        while (read != write) {
            const TouchDrag next = touch_state->drags[read % PABOX_DRAG_QUEUE_CAPACITY];
            if (next.gesture != drag.gesture || next.flags != drag.flags) break;
            drag.dx += next.dx;
            drag.dy += next.dy;
            drag.end_x = next.end_x;
            drag.end_y = next.end_y;
            read++;
        }
        if (drag.flags & PABOX_DRAG_ESCAPE) {
            const _Bool begins = drag.gesture != active_drag;
            active_drag = drag.gesture;
            drag_escape(interface, world, &drag, begins);
            continue;
        }
        if (drag.flags & PABOX_DRAG_CAMERA) {
            apply_pan(drag.dx, drag.dy);
            continue;
        }
        const _Bool begins = drag.gesture != active_drag;
        if (begins) {
            active_drag = drag.gesture;
            scroll_remainder = 0;
            drag_route = is_game_menu_at(drag.x, drag.y) ? DRAG_MENU : DRAG_VIEW;
            if (drag_route == DRAG_VIEW && (drag.flags & PABOX_DRAG_BUILD) &&
                !avatar_active(world) && update_build_area(interface, world, &drag, 1)) {
                drag_route = DRAG_AREA;
            }
        }
        if (drag_route == DRAG_AREA) {
            if (!begins) update_build_area(interface, world, &drag, 0);
        } else if (drag_route == DRAG_MENU) {
            scroll_remainder += drag.dy;
            const int steps = scroll_remainder / MENU_WHEEL_STEP;
            scroll_remainder %= MENU_WHEEL_STEP;
            if (steps) scroll_game_menu(drag.x, drag.y, steps);
        } else if (drag.dx || drag.dy) {
            apply_pan(drag.dx, drag.dy);
        }
    }
    __atomic_store_n(&touch_state->drag_read, read, __ATOMIC_RELEASE);
}

static void apply_zoom(uint64_t command) {
    const int32_t log_scale = (int32_t)(command >> 32);
    unsigned char *app = unlocked_app();
    if (!log_scale || !app) return;

    unsigned char *interface = app + APP_INTERFACE;
    if (block_zoom(interface)) return;

    float *scale = (float *)(interface + CAMERA_SCALE);
    if (!(*scale > 0.0f)) return;
    CameraLimits limits;
    get_limits(interface, &limits);
    float desired = *scale * expf(-(float)log_scale / PABOX_ZOOM_LOG_UNITS);
    if (desired < limits.min_scale) desired = limits.min_scale;
    if (desired > limits.max_scale) desired = limits.max_scale;
    if (desired == *scale) return;

    const int x = (uint16_t)(command >> 16);
    const int y = (uint16_t)command;
    const Position anchor = screen_to_world(interface, x, y);
    *scale = desired;
    *(float *)(interface + CAMERA_TARGET_SCALE) = desired;
    const Position moved = screen_to_world(interface, x, y);
    *(float *)(interface + CAMERA_X) += anchor.x - moved.x;
    *(float *)(interface + CAMERA_Y) += anchor.y - moved.y;
    clamp_camera(interface);
}

__attribute__((visibility("default")))
int SDL_PollEvent(void *event) {
    if (!upstream_poll) upstream_poll = (PollEvent)dlsym((void *)-1, "SDL_PollEvent");
    if (event && area_commit_active()) {
        // Let the original game finish its drag before processing queued camera and pointer input.
        unsigned char *app = *game_app;
        return poll_placement(event, app ? app + APP_INTERFACE : NULL,
                              app ? *(unsigned char **)(app + APP_WORLD) : NULL,
                              app ? *(const unsigned char **)(app + APP_CLONE_BLUEPRINTS) : NULL,
                              app ? (int *)(app + APP_CLONE_TRANSFORM) : NULL);
    }
    const int result = upstream_poll ? upstream_poll(event) : 0;
    if (result) {
        observe_placement_input(event);
        if (touch_state) {
            unsigned char *app = *game_app;
            observe_escape_input(event, app ? app + APP_INTERFACE : NULL,
                                 app ? *(unsigned char **)(app + APP_WORLD) : NULL);
        }
    }
    if (!result && event && touch_state) {
        // Drain touch updates before the game renders the next frame.
        unsigned char *app = *game_app;
        unsigned char *interface = app ? app + APP_INTERFACE : NULL;
        unsigned char *world = app ? *(unsigned char **)(app + APP_WORLD) : NULL;
        if (touch_state->pan_ready) apply_drags(interface, world);
        if (touch_state->zoom_ready && __atomic_load_n(&touch_state->pending_zoom, __ATOMIC_RELAXED)) {
            apply_zoom(__atomic_exchange_n(&touch_state->pending_zoom, 0, __ATOMIC_ACQUIRE));
        }
        if (poll_escape(event, interface, world)) return 1;
        const unsigned char *clone = app ? *(const unsigned char **)(app + APP_CLONE_BLUEPRINTS) : NULL;
        return poll_placement(event, interface, avatar_active(world) ? NULL : world, clone,
                              app ? (int *)(app + APP_CLONE_TRANSFORM) : NULL);
    }
    return result;
}

__attribute__((visibility("default")))
void SDL_GL_SwapWindow(void *window) {
    if (!initialized) {
        initialized = 1;
        initialize();
    }
    if (touch_state) {
        unsigned char *app = *game_app;
        unsigned char *world = app ? *(unsigned char **)(app + APP_WORLD) : NULL;
        const uint8_t avatar_mode = !world ? 0 :
            world[WORLD_ESCAPE_MODE + AVATAR_MODE_ACTIVE] ? 1 :
            world[WORLD_WARDEN_MODE + AVATAR_MODE_ACTIVE] ? 2 : 0;
        __atomic_store_n(&touch_state->avatar_mode, avatar_mode, __ATOMIC_RELAXED);
        __atomic_store_n(&touch_state->character_mode, avatar_mode != 0, __ATOMIC_RELAXED);
        const uint8_t camera_ready = upstream_poll && clamp_camera && camera_locked;
        const uint8_t zoom_ready = camera_ready && screen_to_world && get_limits && block_zoom;
        const uint8_t pan_ready = camera_ready && set_camera_track;
        __atomic_store_n(&touch_state->zoom_ready, zoom_ready, __ATOMIC_RELAXED);
        __atomic_store_n(&touch_state->pan_ready, pan_ready, __ATOMIC_RELAXED);
        const unsigned char *clone = app ? *(const unsigned char **)(app + APP_CLONE_BLUEPRINTS) : NULL;
        finish_placement_frame(app ? app + APP_INTERFACE : NULL, avatar_active(world) ? NULL : world, clone);
        finish_escape_frame(app ? app + APP_INTERFACE : NULL, world);
    }
    if (upstream_swap) upstream_swap(window);
}
