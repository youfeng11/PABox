/* Host regression checks. Compile with -I gamepatch/src/main/cpp/shared.
 * This includes the guest input code with mock game queries; no game assets or process are needed.
 */
#include "../../main/cpp/linux/game_escape.c"

static unsigned char interface_bytes[512], world_bytes[0x4800], input_bytes[0x200], window_bytes[0x50];
static unsigned char objects[5][0x80];
static unsigned char *input_pointer = input_bytes, *window_pointer = window_bytes;
static GameTouchState shared;
static int removed[5], queries, context_clicks;
static _Bool stop_available, surrender_mode;

void *dlsym(void *handle, const char *name) { (void)handle; (void)name; return NULL; }
_Bool is_game_menu_at(int x, int y) { (void)x; (void)y; return 0; }
void scroll_game_menu(int x, int y, int steps) { (void)x; (void)y; (void)steps; }
static Position transform(void *p, int x, int y) { (void)p; return (Position){x, y}; }
static _Bool intro(void *p) { return ((unsigned char *)p)[0x1da] != 0; }
static _Bool entity(int type) { return type == 1; }
static _Bool dead(const void *p) { return *(const float *)((const unsigned char *)p + 0x68) >= 1.0f; }
static _Bool broken(const void *p) { return *(const float *)((const unsigned char *)p + 0x68) >= 0.7f; }
static _Bool attack_ready(void *p) { (void)p; return 1; }
static _Bool can_stop(void *p) { (void)p; return stop_available; }
static _Bool surrender(void *p) { (void)p; return surrender_mode; }
static int right_mode(void *p) { (void)p; return 0; }
static uint32_t clock_ticks(void) { return 1000; }
static void right_press(void *p, const Position *point) { (void)p; (void)point; context_clicks++; }
static unsigned char *lookup(void *world, const uint64_t *id) {
    (void)world;
    for (int i = 0; i < 5; i++) if (!removed[i] && *(uint64_t *)(objects[i] + OBJECT_ID) == *id) return objects[i];
    return NULL;
}
static void find(void *mode, const Position *point, unsigned char **person, unsigned char **object) {
    (void)mode; queries++;
    *person = objects[point->x > 10.0f ? 1 : 0];
    *object = objects[point->y > 10.0f ? 4 : point->x > 10.0f ? 2 : 3];
}
static void setup(void) {
    state = &shared; input = &input_pointer; window = &window_pointer;
    to_world = transform; find_target = find; get_object = lookup;
    right_action = right_mode; right_click = right_press; can_attack = attack_ready;
    is_intro = intro; is_entity = entity; is_dead = dead; is_broken = broken; ticks = clock_ticks;
    can_end_fight = can_stop; will_surrender = surrender;
    stop_available = surrender_mode = 0;
    controls_checked_at = 0;
    world_bytes[ESCAPE_MODE + ACTIVE] = 1;
    world_bytes[ESCAPE_MODE + 0x1da] = 0;
    *(int *)(window_bytes + WINDOW_WIDTH) = 800;
    *(int *)(window_bytes + WINDOW_HEIGHT) = 600;
    *(float *)(interface_bytes + CAMERA_SCALE) = 0.05f;
    shared.escape_enabled = 1;
    shared.pending_escape = 0;
    click_phase = 0;
    selected_world = world_bytes;
    reset_target();
    queries = context_clicks = 0;
    for (int i = 0; i < 5; i++) {
        removed[i] = 0;
        *(uint64_t *)(objects[i] + OBJECT_ID) = 101 + i;
        *(int *)(objects[i] + 0x40) = i < 3 ? 1 : 2;
        *(float *)(objects[i] + 0x68) = 0;
        *(Position *)(objects[i] + OBJECT_POSITION) = (Position){10.0f + 0.2f * i, 10.0f};
    }
}
static void select(int object) {
    candidate_count = 1;
    candidates[0] = (TargetCandidate){101 + object, *(Position *)(objects[object] + OBJECT_POSITION), 0};
    select_candidate(world_bytes, 0);
}

#if defined(_WIN32)
__declspec(dllexport)
#endif
int run_game_escape_tests(void) {
    setup(); select(0);
    *(float *)(objects[0] + 0x68) = 0.5f;
    update_target(interface_bytes, world_bytes);
    if (selected_id != 101 || queries) return 1; /* A living, injured person stays selected. */
    *(float *)(objects[0] + 0x68) = 1.0f;
    pending_right_click = 1;
    update_target(interface_bytes, world_bytes);
    if (selected_id != 102 || selected_terminal || pending_right_click || context_clicks) return 2;

    setup(); select(3);
    *(float *)(objects[3] + 0x68) = 0.2f;
    update_target(interface_bytes, world_bytes);
    if (selected_id != 104 || queries) return 3; /* Partial damage is not native IsBroken. */
    *(float *)(objects[3] + 0x68) = 0.7f;
    update_target(interface_bytes, world_bytes);
    if (selected_id != 105 || selected_entity || context_clicks) return 4;
    removed[4] = 1;
    update_target(interface_bytes, world_bytes);
    if (aimed || selected_id != UINT64_MAX || !targets_exhausted) return 5;
    finish_escape_frame(interface_bytes, world_bytes);
    if (shared.escape_feedback & ((uint64_t)8 << 40)) return 6; /* Stop the held attack. */
    const int before = queries;
    unsigned char event[64];
    poll_escape(event, interface_bytes, world_bytes);
    if (queries != before) return 7; /* No repeated nearby scans after exhaustion. */
    aim_at(interface_bytes, world_bytes, 10, 10, 40);
    finish_escape_frame(interface_bytes, world_bytes);
    if (targets_exhausted || !(shared.escape_feedback & ((uint64_t)8 << 40))) return 8;

    setup();
    *(float *)(objects[0] + 0x68) = 1.0f;
    select(0);
    update_target(interface_bytes, world_bytes);
    if (selected_id != 101 || queries) return 9; /* Explicit interaction with a corpse is preserved. */

    setup(); select(0);
    removed[0] = 1;
    update_target(interface_bytes, world_bytes);
    if (selected_id != 102 || context_clicks) return 10;

    setup(); select(0);
    *(int *)(window_bytes + WINDOW_WIDTH) = 202;
    *(float *)(objects[0] + 0x68) = 1.0f;
    update_target(interface_bytes, world_bytes);
    if (!targets_exhausted || aimed) return 11; /* Automatic selection stays on screen. */

    setup(); select(0);
    world_bytes[ESCAPE_MODE + 0x1da] = 1;
    finish_escape_frame(interface_bytes, world_bytes);
    if (shared.escape_ready) return 12; /* Admission intro still receives native mouse clicks. */
    setup();
    shared.escape_enabled = 0;
    stop_available = surrender_mode = 1;
    finish_escape_frame(interface_bytes, world_bytes);
    if ((shared.escape_feedback & ((uint64_t)96 << 40)) != ((uint64_t)96 << 40)) return 13;
    if (shared.escape_feedback & ((uint64_t)4 << 40)) return 14; /* No aiming is required to surrender. */
    stop_available = surrender_mode = 0;
    controls_checked_at = 0;
    finish_escape_frame(interface_bytes, world_bytes);
    if (shared.escape_feedback & ((uint64_t)96 << 40)) return 15;

    setup(); select(0);
    *(float *)(window_bytes + WINDOW_SCALE_X) = 2.0f;
    *(float *)(window_bytes + WINDOW_SCALE_Y) = 4.0f;
    *(Position *)(objects[0] + OBJECT_POSITION) = (Position){14.5f, 12.0f};
    uint64_t aligned_event[8] = {0};
    unsigned char *button = (unsigned char *)aligned_event;
    *(uint32_t *)button = 0x401; button[16] = 1;
    *(int32_t *)(button + 20) = 5; *(int32_t *)(button + 24) = 7;
    observe_escape_input(button, interface_bytes, world_bytes);
    if (*(int32_t *)(button + 20) != 145 || *(int32_t *)(button + 24) != 60) return 16;
    if (*(int *)(input_bytes + MOUSE_X) != 290 || *(int *)(input_bytes + MOUSE_Y) != 240) return 17;
    if (selected_id != 101 || queries || context_clicks) return 18;

    // A delayed button release must not move the mouse back to the previous attack point.
    *(Position *)(objects[0] + OBJECT_POSITION) = (Position){12.0f, 10.0f};
    *(uint32_t *)button = 0x402;
    observe_escape_input(button, interface_bytes, world_bytes);
    if (*(int32_t *)(button + 20) != 120 || *(int32_t *)(button + 24) != 50) return 19;

    // Right-click keeps the native action path, using the same live target.
    *(uint32_t *)button = 0x401; button[16] = 3;
    observe_escape_input(button, interface_bytes, world_bytes);
    if (!pending_right_click || context_clicks) return 20;
    poll_escape(event, interface_bytes, world_bytes);
    if (pending_right_click || context_clicks != 1) return 21;

    // Simulation can advance after input polling; publish the position drawn by this frame.
    *(Position *)(objects[0] + OBJECT_POSITION) = (Position){15.0f, 11.0f};
    finish_escape_frame(interface_bytes, world_bytes);
    if (((shared.escape_feedback >> 16) & 65535) != 300 ||
        (shared.escape_feedback & 65535) != 220) return 22;
    if (queries) return 23; /* Tracking a living target never rescans the world. */

    shared.escape_enabled = 0;
    *(int32_t *)(button + 20) = 5; *(int32_t *)(button + 24) = 7;
    observe_escape_input(button, interface_bytes, world_bytes);
    if (*(int32_t *)(button + 20) != 5 || *(int32_t *)(button + 24) != 7) return 24;
    shared.escape_enabled = 1;
    world_bytes[ESCAPE_MODE + 0x1da] = 1;
    observe_escape_input(button, interface_bytes, world_bytes);
    if (*(int32_t *)(button + 20) != 5 || *(int32_t *)(button + 24) != 7) return 25;
    return 0;
}
#if defined(_WIN32)
int DllMain(void *module, unsigned reason, void *reserved) {
    (void)module; (void)reason; (void)reserved; return 1;
}
#else
int main(void) { return run_game_escape_tests(); }
#endif
