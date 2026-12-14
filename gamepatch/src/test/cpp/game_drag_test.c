/* Compile with -ffunction-sections -Wl,--gc-sections and the shared include directory. */
#include <assert.h>
#include "../../main/cpp/linux/game_touch_state.c"

static GameTouchState shared;
static unsigned char app[0x1200], world[0x4800], *instance = app;
static int scroll, pan_count, cancel_count;
static uint32_t milliseconds;

static uint32_t clock_ms(void) { return milliseconds; }
static void pan(void *p) { (void)p; pan_count++; }
_Bool is_game_menu_at(int x, int y) { (void)y; return x < 100; }
void scroll_game_menu(int x, int y, int steps) {
    assert(is_game_menu_at(x, y));
    scroll += steps;
}
_Bool drag_build(unsigned char *ui, unsigned char *map, const unsigned char *clone,
                 const TouchDrag *d, _Bool first) {
    (void)ui; (void)map; (void)clone; (void)d; (void)first;
    return 1;
}
void cancel_build_drag(void) { cancel_count++; }
void drag_escape(unsigned char *ui, unsigned char *map, const TouchDrag *d, _Bool first) {
    (void)ui; (void)map; (void)d; (void)first;
}

static void send(int gesture, int x, int dy, int flags) {
    shared.drags[shared.drag_write++] = (TouchDrag){
        .gesture = gesture, .x = x, .dy = dy * PABOX_PAN_SUBPIXELS, .flags = flags,
    };
    apply_drags(app + APP_INTERFACE, world, NULL);
}

int main(void) {
    touch_state = &shared;
    game_app = &instance;
    menu_ticks = clock_ms;
    clamp_camera = pan;
    *(unsigned char **)(app + APP_WORLD) = world;
    *(float *)(app + APP_INTERFACE + CAMERA_SCALE) = 1;
    *(uint64_t *)(app + APP_INTERFACE + CAMERA_TRACKED_OBJECT) = UINT64_MAX;
    send(1, 20, 24, PABOX_DRAG_BUILD);
    send(1, 20, 5000, PABOX_MENU_FLING);
    milliseconds += 120;
    apply_drags(NULL, NULL, NULL);
    assert(scroll > 1 && scroll <= 6 && pan_count == 0);
    const int before = scroll;
    send(2, 0, 0, PABOX_TOUCH_STOP);
    milliseconds += 110;
    apply_drags(NULL, NULL, NULL);
    assert(scroll == before && !fling.velocity);
    send(2, 400, 240, 0);
    send(2, 400, 5000, PABOX_MENU_FLING);
    assert(!fling.velocity && pan_count == 1 && scroll == before);
    send(3, 400, 82, PABOX_DRAG_BUILD);
    send(3, 400, 900, PABOX_MENU_FLING);
    assert(!fling.velocity && pan_count == 1);
    send(3, 400, 0, PABOX_CANCEL_DRAG);
    assert(cancel_count == 1);
    send(4, 0, 0, PABOX_DRAG_CAMERA);
    assert(pan_count == 2 && scroll == before);
    return 0;
}
