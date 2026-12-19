/* Compile with -I gamepatch/src/main/cpp/shared. Exercise the real SDL-side gesture code. */
#include <assert.h>
#include "../../main/cpp/linux/game_placement.c"
#include "../../main/cpp/linux/game_room_menu.c"

static unsigned char ui[0x100], map[0x1400], mouse[0x200], window[0x50], object[0x150], blueprint[0x80];
static unsigned char *mouse_ptr = mouse, *window_ptr = window;
static GameTouchState shared;
static unsigned char event[64];
static _Bool not_special(float x, float y) { (void)x; (void)y; return 0; }
static _Bool no_dialog(void *p, int kind, int x, int y) {
    (void)p; (void)kind; (void)x;
    return y < 900;
}
static _Bool no(int id) { (void)id; return 0; }
static _Bool pipe_object(int id) { return id == 3; }
static const unsigned char *lookup(int id) { (void)id; return object; }
static Position transform(void *p, int x, int y) { (void)p; return (Position){x / 32.f, y / 32.f}; }
static void source(void *p, int x, int y, int w, int h, _Bool a, _Bool b) {
    (void)p; (void)x; (void)y; (void)a; (void)b;
    *(int *)(blueprint + CLONE_WIDTH) = w;
    *(int *)(blueprint + CLONE_HEIGHT) = h;
}
static void commit(void *p) { (void)p; }
static int deselections;
static void reset_item(void *interface, int material, int category) {
    assert(interface == ui && material == -1 && category == -1);
    deselections++;
    *(int *)(ui + MATERIAL) = material;
    *(int *)(ui + MATERIAL_CATEGORY) = category;
}
static void reset_mode(void *interface, int mode) {
    assert(interface == ui && mode == 0);
    deselections++;
    *(int *)(ui + MODE) = 0;
    *(int *)(ui + MATERIAL) = -1;
}
static void select_tool(int mode, int material) {
    *(int *)(ui + MODE) = mode;
    *(int *)(ui + MATERIAL) = material;
    finish_placement_frame(ui, map, blueprint);
}
static int drag(int x, int y, int ex, int ey, int first) {
    TouchDrag d = {.x=x, .y=y, .end_x=ex, .end_y=ey, .flags=PABOX_DRAG_HELD};
    return drag_build(ui, map, blueprint, &d, first);
}
static void command(int cmd) {
    shared.pending_placement = (uint64_t)cmd << 32;
    poll_placement(event, ui, map, blueprint, NULL);
    finish_placement_frame(ui, map, blueprint);
}

static uint64_t units[2] = {12, 0};
static unsigned char actor[0x120], doctor[0x120];
static unsigned char *find_actor(void *w, const uint64_t *id) {
    assert(w == map);
    return *id == 12 ? actor : *id == 13 ? doctor : NULL;
}
static void clear_units(void *p) { *(int *)((unsigned char *)p + SELECTION_COUNT) = 0; }
static _Bool staff(int type) { return type == 105; }
static _Bool available(void *unit) { return unit == actor || unit == doctor; }
static _Bool emergency(void *unit) {
    const int type = int_at(unit, OBJECT_TYPE);
    return type == 106 || type == 108 || type == 112;
}

static void peek(void *p, const Position *position) {
    assert(p == ui && position->y < 900.f / 32);
    *(uint64_t *)(ui + HOVERED_ID) = position->x == 5.25f ? 12 : position->x == 6.75f ? 13 : UINT64_MAX;
}
static _Bool contains_unit(void *p, const uint64_t *id) {
    assert(p == ui);
    for (int i = 0; i < int_at(ui, SELECTION_COUNT); ++i) if (units[i] == *id) return 1;
    return 0;
}
static void add_unit(void *p, const uint64_t *id) {
    const int count = int_at(ui, SELECTION_COUNT);
    assert(!contains_unit(p, id) && count >= 0 && count < 2);
    units[count] = *id;
    *(int *)(ui + SELECTION_COUNT) = count + 1;
}
static void remove_unit(void *p, const uint64_t *id) {
    assert(contains_unit(p, id));
    if (units[0] == *id) units[0] = units[1];
    --*(int *)(ui + SELECTION_COUNT);
}
static void tap_unit(int x, int count) {
    shared.pending_placement = ((uint64_t)PABOX_PLACE_TAP << 32) | ((uint64_t)x << 16) | 180;
    assert(!poll_placement(event, ui, map, blueprint, NULL));
    finish_placement_frame(ui, map, blueprint);
    assert(click.phase == CLICK_IDLE && shared.selected_staff == count && !area.visible);
}

static void finish_input(void) {
    while (click.phase != CLICK_IDLE) command(0);
}

static void test_staff(void) {
    select_tool(MODE_STAFF, -1);
    assert((shared.placement_status & PABOX_PLACE_TOOLBAR) && !(shared.placement_status & PABOX_PLACE_ARMED));
    select_tool(MODE_STAFF, 105);
    assert((shared.placement_status & PABOX_PLACE_ARMED) && !(shared.placement_status & PABOX_ROTATE_AVAILABLE));
    shared.pending_placement = ((uint64_t)PABOX_PLACE_TAP << 32) | (160u << 16) | 128;
    assert(!poll_placement(event, ui, map, blueprint, NULL));
    finish_placement_frame(ui, map, blueprint);
    assert(has_preview && preview.x == 5.5f && preview.y == 4.5f && click.phase == CLICK_IDLE);
    TouchDrag away = {.x=640, .y=650, .end_x=192, .end_y=224};
    assert(!drag_build(ui, map, blueprint, &away, 1));
    assert(drag(176, 144, 225, 257, 1));
    command(PABOX_PLACE_CONFIRM);
    assert(click.phase == CLICK_PRESS && !click.drag && !click.secondary);
    assert(!(shared.placement_status & PABOX_PLACE_CAN_CONFIRM));
    assert(poll_placement(event, ui, map, blueprint, NULL));
    assert(((MouseEvent *)event)->type == SDL_MOUSE_DOWN && ((MouseEvent *)event)->button == SDL_LEFT_BUTTON);
    finish_placement_frame(ui, map, blueprint);
    assert(poll_placement(event, ui, map, blueprint, NULL));
    assert(((MouseEvent *)event)->type == SDL_MOUSE_UP);
    finish_placement_frame(ui, map, blueprint);
    assert(has_preview && preview.x == 7.5f && preview.y == 8.5f && click.phase == CLICK_IDLE);
    assert((shared.placement_status & PABOX_PLACE_PREVIEW) && (shared.placement_status & PABOX_PLACE_CAN_CONFIRM));
    const uint64_t anchor = shared.area_bounds;
    command(0);
    assert(click.phase == CLICK_IDLE);
    command(PABOX_PLACE_CONFIRM);
    assert(click.phase == CLICK_PRESS && click.confirm && !click.drag);
    assert(!(shared.placement_status & PABOX_PLACE_CAN_CONFIRM));
    finish_input();
    assert(has_preview && shared.area_bounds == anchor && !submitted);
    assert(shared.placement_status & PABOX_PLACE_CAN_CONFIRM);
    assert(drag(96, 128, 96, 128, 1));
    command(0);
    assert(shared.placement_status & PABOX_PLACE_CAN_CONFIRM);
    cancel_build_drag();
    command(0);
    assert(has_preview && !submitted && preview.x == 7.5f && preview.y == 8.5f);
    assert(shared.placement_status & PABOX_PLACE_CAN_CONFIRM);
    command(PABOX_PLACE_CANCEL);
    assert(!has_preview && selected.mode == MODE_STAFF && selected.material == -1 && click.phase == CLICK_IDLE);
    assert((shared.placement_status & PABOX_PLACE_TOOLBAR) && !(shared.placement_status & PABOX_PLACE_ARMED));
}

static unsigned char toolbar[0xe0];
static IconData room_items[3] = {{5, ROOMS, 1, {0}}, {7, ROOMS, 1, {0}}};
static int icons_added, frames_drawn;
static void insert_test_icon(void *list, const IconData *item, int index) {
    assert(list == toolbar + ICONS && index == 0 && item->id == 5);
    room_items[2] = room_items[1];
    room_items[1] = room_items[0];
    room_items[0] = *item;
    *(int *)(toolbar + ICON_COUNT) = 3;
}
static void add_test_icon(void *box, const GameString *name, const GameString *label,
                          const GameString *image, unsigned tag) {
    assert(box == window && name->length == 4 && tag == CLEAR_TAG && image->length == 0);
    assert(label->length == 4 && ((const uint32_t *)label->data)[0] == 0x6e05);
    icons_added++;
}
static void draw_test_item(void *source, RenderEvent *event) {
    assert(source == toolbar && event->item[0xc8] && event->highlight);
    ++frames_drawn;
}

static void test_room_palette(void) {
    menu_state = &shared;
    add_icon = add_test_icon;
    insert_icon = insert_test_icon;
    render_item = draw_test_item;
    static void *no_renderer;
    renderer = &no_renderer;
    *(IconData **)(toolbar + ICONS) = room_items;
    *(int *)(toolbar + ICON_COUNT) = 2;
    *(int *)(toolbar + TOOLBAR_MODE) = ROOMS;
    shared.room_tool_label[0] = 0x6e05;
    shared.room_tool_label[1] = 0x7a7a;
    shared.room_tool_label[2] = 0x623f;
    shared.room_tool_label[3] = 0x95f4;
    assert(!pabox_room_menu.insert(toolbar, window));
    shared.room_tool_enabled = 1;
    shared.character_mode = 1;
    assert(!pabox_room_menu.insert(toolbar, window));
    shared.character_mode = 0;
    assert(pabox_room_menu.insert(toolbar, window) == 1);
    assert(icons_added == 1 && room_items[1].id == 5 && room_items[2].id == 7);
}

static void tap_eraser(void) {
    pabox_room_menu.click();
    assert(!poll_placement(event, ui, map, blueprint, NULL));
    finish_placement_frame(ui, map, blueprint);
}

static void test_clear_rooms(void) {
    select_tool(MODE_ROOMS, -1);
    assert(shared.map_tool == PABOX_MAP_DEFAULT);
    tap_eraser();
    assert(shared.map_tool == PABOX_CLEAR_ROOMS && (shared.placement_status & PABOX_PLACE_ARMED));
    assert(!area.visible && click.phase == CLICK_IDLE);
    RenderEvent frame = {.item=object};
    pabox_room_menu.render(toolbar, &frame);
    assert(frames_drawn == 1);
    tap_eraser();
    assert(!map_tool);
    tap_eraser();
    shared.pending_placement = ((uint64_t)PABOX_PLACE_TAP << 32) | (80u << 16) | 144;
    assert(!poll_placement(event, ui, map, blueprint, NULL));
    finish_placement_frame(ui, map, blueprint);
    assert(shared.area_size == ((1u << 16) | 1u));
    assert(shared.placement_status & PABOX_AREA_REMOVAL);
    assert(shared.placement_status & PABOX_PLACE_CAN_CONFIRM);
    command(PABOX_PLACE_CONFIRM);
    assert(click.phase == CLICK_PRESS && click.secondary && !click.drag);
    finish_input();
    assert(((MouseEvent *)event)->button == SDL_RIGHT_BUTTON);
    assert(!area.visible && shared.map_tool == PABOX_MAP_DEFAULT && selected.material == -1);

    // An existing blue room preview must not be silently reused as a removal.
    select_tool(MODE_ROOMS, 2);
    assert(drag(80, 80, 240, 320, 1));
    tap_eraser();
    assert(!area.visible && selected.material == -1);
    assert(drag(240, 320, 80, 80, 1));
    command(0);
    assert(shared.placement_status & PABOX_AREA_REMOVAL);
    command(PABOX_PLACE_CANCEL);
    assert(!area.visible && selected.mode == MODE_ROOMS && selected.material == -1);
    assert(shared.map_tool == PABOX_MAP_DEFAULT && click.phase == CLICK_IDLE);

    tap_eraser();
    assert(drag(80, 80, 240, 320, 1));
    command(PABOX_PLACE_CONFIRM);
    assert(click.phase == CLICK_PRESS && click.secondary && click.drag);
    command(0);
    assert(((MouseEvent *)event)->button == SDL_RIGHT_BUTTON && click.phase == CLICK_DRAG);
    command(0);
    assert(((MouseMotionEvent *)event)->buttons == 4 && click.phase == CLICK_RELEASE);
    command(0);
    assert(((MouseEvent *)event)->type == SDL_MOUSE_UP && ((MouseEvent *)event)->button == SDL_RIGHT_BUTTON);
    assert(!area.visible && shared.map_tool == PABOX_MAP_DEFAULT && selected.material == -1);
    tap_eraser();
    select_tool(MODE_ROOMS, 2);
    assert(!map_tool);
    assert(drag(80, 80, 240, 320, 1));
    command(0);
    assert(!(shared.placement_status & PABOX_AREA_REMOVAL));
    command(PABOX_PLACE_CONFIRM);
    assert(!click.secondary);
    finish_input();

    // Ignore a stale action if a new toolbar or world takes over before the press.
    tap_eraser();
    assert(drag(80, 80, 240, 320, 1));
    command(PABOX_PLACE_CONFIRM);
    select_tool(MODE_FLOORING, -1);
    command(0);
    assert(click.phase == CLICK_IDLE && !area.visible);
    tap_eraser();
    assert(shared.map_tool == PABOX_MAP_DEFAULT && !map_tool);
    select_tool(MODE_ROOMS, -1);
    tap_eraser();
    assert(drag(80, 80, 240, 320, 1));
    command(PABOX_EXIT_BUILD);
    assert(!area.visible && shared.map_tool == PABOX_MAP_DEFAULT);
}

static void test_management(void) {
    world_object = find_actor;
    clear_selection = clear_units;
    can_move = available;
    is_staff = staff;
    select_tool(MODE_PLANNING, 1);
    assert(shared.map_tool == PABOX_MAP_ROUTES);
    select_tool(MODE_DEPLOYMENT, 1);
    assert(shared.map_tool == PABOX_MAP_ROUTES);
    select_tool(0, -1);
    peek_under_position = peek;
    is_selected = contains_unit;
    add_to_selection = add_unit;
    remove_from_selection = remove_unit;
    *(uint64_t **)(ui + SELECTED_IDS) = units;
    *(int *)(doctor + OBJECT_TYPE) = 105;
    *(int *)(ui + SELECTION_COUNT) = 1;
    *(int *)(actor + OBJECT_TYPE) = 105;
    command(0);
    assert(shared.selected_staff == 1 && shared.map_tool == PABOX_MAP_MANAGEMENT);
    assert(!(shared.placement_status & PABOX_PLACE_ARMED));
    assert(!drag(80, 80, 240, 320, 1));
    assert(!shared.staff_multiselect);
    tap_unit(216, 1);
    assert(units[0] == 13);
    tap_unit(216, 1); // Re-tapping the selected staff keeps it selected.
    tap_unit(168, 1);
    assert(units[0] == 12);
    command(PABOX_TOGGLE_STAFF_MULTI);
    finish_placement_frame(ui, map, blueprint);
    assert(shared.staff_multiselect);
    tap_unit(216, 2);
    tap_unit(168, 1);
    assert(units[0] == 13);
    tap_unit(168, 2);
    assert(units[1] == 12);
    shared.pending_placement = ((uint64_t)PABOX_PLACE_TAP << 32) | (100u << 16) | 180;
    poll_placement(event, ui, map, blueprint, NULL);
    assert(click.secondary);
    finish_input();
    assert(((MouseEvent *)event)->button == SDL_RIGHT_BUTTON);
    shared.pending_placement = ((uint64_t)PABOX_PLACE_TAP << 32) | (100u << 16) | 933;
    poll_placement(event, ui, map, blueprint, NULL);
    assert(!click.secondary);
    finish_input();
    tap_unit(216, 1);
    tap_unit(168, 0);
    assert(!(shared.placement_status & PABOX_PLACE_TOOLBAR));
    units[0] = 12;
    *(int *)(ui + SELECTION_COUNT) = 1;
    *(int *)(actor + OBJECT_TYPE) = 20;
    command(0);
    assert(!shared.selected_staff);
    *(int *)(actor + OBJECT_TYPE) = 105;
    command(PABOX_TOGGLE_STAFF_MULTI);
    tap_unit(216, 2);
    command(PABOX_CLEAR_UNITS);
    assert(!shared.selected_staff && int_at(ui, SELECTION_COUNT) == 0 && !shared.staff_multiselect);
    units[0] = 12;
    *(int *)(ui + SELECTION_COUNT) = 1;
    command(PABOX_TOGGLE_STAFF_MULTI);
    finish_placement_frame(ui, map, blueprint);
    assert(shared.staff_multiselect);
    tap_unit(216, 2);
    command(PABOX_TOGGLE_STAFF_MULTI);
    finish_placement_frame(ui, map, blueprint);
    assert(!shared.staff_multiselect && shared.selected_staff == 2);
    tap_unit(168, 1); // Leaving multi-select replaces the group on the next staff tap.
    assert(units[0] == 12);
    command(PABOX_TOGGLE_STAFF_MULTI);
    select_tool(MODE_PLANNING, 1);
    assert(!shared.staff_multiselect);
    select_tool(0, -1);
    command(PABOX_CLEAR_UNITS);
    command(PABOX_TOGGLE_STAFF_MULTI); // No hidden mode can be enabled with an empty selection.
    finish_placement_frame(ui, map, blueprint);
    assert(!shared.staff_multiselect);
    // Simulate selection made by the original game, bypassing all touch commands.
    units[0] = 13;
    *(int *)(ui + SELECTION_COUNT) = 1;
    select_tool(MODE_SELECTION, -1);
    assert(shared.selected_staff == 1 && shared.map_tool == PABOX_MAP_MANAGEMENT);
    tap_unit(168, 1);
    assert(units[0] == 12);
    shared.pending_placement = ((uint64_t)PABOX_PLACE_TAP << 32) | (100u << 16) | 180;
    assert(poll_placement(event, ui, map, blueprint, NULL));
    assert(click.secondary);
    finish_input();
    // A stale or non-commandable first entry must not conceal a selected staff member.
    units[0] = UINT64_MAX;
    units[1] = 13;
    *(int *)(ui + SELECTION_COUNT) = 2;
    finish_placement_frame(ui, map, blueprint);
    assert(shared.selected_staff == 1 && shared.map_tool == PABOX_MAP_MANAGEMENT);
    units[0] = 12;
    *(int *)(actor + OBJECT_TYPE) = 20;
    finish_placement_frame(ui, map, blueprint);
    assert(shared.selected_staff == 1);
    *(int *)(doctor + OBJECT_TYPE) = 20;
    finish_placement_frame(ui, map, blueprint);
    assert(!shared.selected_staff);
    *(int *)(actor + OBJECT_TYPE) = *(int *)(doctor + OBJECT_TYPE) = 105;
    command(PABOX_CLEAR_UNITS);
    assert(!shared.selected_staff && !shared.staff_multiselect);
    command(PABOX_CANCEL_JOBS);
    assert(drag(80, 80, 240, 320, 1));
    command(0);
    assert(shared.placement_status & PABOX_AREA_REMOVAL);
    assert(click.phase == CLICK_IDLE);
    command(PABOX_PLACE_CONFIRM);
    assert(click.area && click.secondary && click.drag);
    finish_input();
    assert(((MouseEvent *)event)->button == SDL_RIGHT_BUTTON && shared.map_tool == PABOX_MAP_MANAGEMENT);
    command(PABOX_CANCEL_JOBS);
    assert(map_tool == PABOX_CANCEL_JOBS);
    units[0] = 12;
    *(int *)(ui + SELECTION_COUNT) = 1;
    finish_placement_frame(ui, map, blueprint);
    assert(shared.selected_staff == 1 && shared.map_tool == PABOX_MAP_MANAGEMENT);
    assert(!map_tool && !area.visible);
    command(PABOX_CLEAR_UNITS);
    // Emergency service units need not carry the regular Staff material flag.
    is_emergency_service = emergency;
    for (int type = 106; type <= 112; type += type == 106 ? 2 : 4) {
        assert(!staff(type));
        *(int *)(actor + OBJECT_TYPE) = *(int *)(doctor + OBJECT_TYPE) = type;
        units[0] = 12;
        *(int *)(ui + SELECTION_COUNT) = 1;
        select_tool(MODE_SELECTION, -1);
        assert(shared.selected_staff == 1 && shared.map_tool == PABOX_MAP_MANAGEMENT);
        tap_unit(216, 1);
        assert(units[0] == 13);
        command(PABOX_TOGGLE_STAFF_MULTI);
        tap_unit(168, 2);
        assert(shared.staff_multiselect && shared.selected_staff == 2);
        shared.pending_placement = ((uint64_t)PABOX_PLACE_TAP << 32) | (100u << 16) | 180;
        assert(poll_placement(event, ui, map, blueprint, NULL));
        assert(click.secondary);
        finish_input();
        command(PABOX_CLEAR_UNITS);
        assert(!shared.selected_staff && !shared.staff_multiselect);
    }
    // A missing optional predicate keeps regular staff supported.
    *(int *)(actor + OBJECT_TYPE) = *(int *)(doctor + OBJECT_TYPE) = 105;
    is_emergency_service = NULL;
    units[0] = 12;
    *(int *)(ui + SELECTION_COUNT) = 1;
    finish_placement_frame(ui, map, blueprint);
    assert(shared.selected_staff == 1);
    command(PABOX_CLEAR_UNITS);
}

int main(void) {
    touch_state = &shared;
    select_mode = reset_mode;
    select_material = reset_item;
    input_manager = &mouse_ptr;
    dialog_manager = window_manager = &window_ptr;
    window_at = no_dialog;
    special_at = not_special;
    get_object = lookup;
    is_bridge = is_stepping_stones = is_cable = no;
    is_pipe = pipe_object;
    screen_to_world = transform;
    set_clone_source = source;
    commit_clone_source = commit;
    *(float *)(ui + CAMERA_SCALE) = 1.f / 32;
    *(int *)(map + WORLD_WIDTH) = *(int *)(map + WORLD_HEIGHT) = 32;
    *(int *)(window + WINDOW_WIDTH) = *(int *)(window + WINDOW_HEIGHT) = 1024;

    select_tool(MODE_OBJECTS, 3);
    TouchDrag ground = {.x=720, .y=640, .end_x=128, .end_y=192};
    assert(!drag_build(ui, map, blueprint, &ground, 1));
    assert(!has_preview && !area.visible);
    assert(!drag(40, 935, 120, 400, 1));
    assert(drag(48, 48, 128, 192, 1));
    assert(has_preview && preview.x == 4.5f && preview.y == 6.5f);
    assert(drag(48, 48, 150, 952, 0) && preview.y == 6.5f);
    assert(!drag_build(ui, map, blueprint, &ground, 1));
    assert(preview.x == 4.5f && preview.y == 6.5f);
    TouchDrag on_preview = {.x=128, .y=192, .end_x=80, .end_y=32};
    assert(drag_build(ui, map, blueprint, &on_preview, 1));
    assert(drag(128, 192, 96, 64, 0));
    command(0);
    assert((shared.placement_status & PABOX_PLACE_CAN_CONFIRM));
    assert((int)(shared.area_bounds >> 48) == 112);
    cancel_build_drag();
    assert(preview.x == 4.5f && preview.y == 6.5f);
    assert(drag(64, 64, 224, 96, 1));
    cancel_build_drag();
    assert(has_preview && preview.x == 4.5f && preview.y == 6.5f);
    command(PABOX_PLACE_CANCEL);
    assert(!has_preview && !drag(40, 40, 80, 80, 0));
    assert(deselections == 1 && selected.mode == MODE_OBJECTS && selected.material == -1);
    assert((shared.placement_status & PABOX_PLACE_TOOLBAR) && !(shared.placement_status & PABOX_PLACE_ARMED));
    assert(!drag(40, 40, 80, 80, 1));
    select_tool(MODE_ROOMS, 1);
    assert(drag(32, 32, 160, 128, 1));
    command(PABOX_HIDE_PREVIEW);
    assert(!area.visible && deselections == 1 && selected.mode == MODE_ROOMS);
    assert(drag(32, 32, 160, 128, 1));
    command(PABOX_PLACE_CANCEL);
    assert(!area.visible && deselections == 2 && selected.mode == MODE_ROOMS && selected.material == -1);
    select_tool(MODE_ROOMS, 2);
    assert(drag(32, 32, 160, 128, 1));
    command(PABOX_EXIT_BUILD);
    assert(!area.visible && selected.mode == 0);

    select_tool(MODE_ROOMS, 1);
    assert(drag(80, 80, 240, 208, 1)); // (2,2)..(7,6)
    assert(!drag_build(ui, map, blueprint, &ground, 1));
    assert(area.anchor.x == 2 && area.end.x == 7);
    TouchDrag inside = {.x=130, .y=130, .end_x=226, .end_y=194};
    assert(drag_build(ui, map, blueprint, &inside, 1));
    assert(area.anchor.x == 5 && area.end.x == 10 && area.anchor.y == 4 && area.end.y == 8);
    assert(drag(130, 130, 1010, 0, 0));
    assert(area.anchor.x == 26 && area.end.x == 31 && area.anchor.y == 0 && area.end.y == 4);
    cancel_build_drag();
    assert(area.anchor.x == 2 && area.end.x == 7 && area.end.y == 6);
    assert(drag(255, 130, 310, 330, 1)); // edge affects one dimension only
    assert(area.end.x == 9 && area.end.y == 6);
    assert(drag(320, 224, 360, 296, 1));
    assert(area.end.x == 11 && area.end.y == 9);
    command(0);
    const uint64_t bounds = shared.area_bounds;
    command(PABOX_PLACE_CONFIRM);
    finish_input();
    assert(area.visible && bounds == shared.area_bounds && submitted);
    command(PABOX_PLACE_CONFIRM);
    assert(click.phase == CLICK_IDLE);
    select_tool(MODE_UTILITIES, 2);
    assert(drag(64, 64, 176, 140, 1));
    assert(has_preview && !area.visible);
    select_tool(MODE_UTILITIES, 3);
    assert(!area.visible);
    assert(drag(64, 64, 176, 140, 1));
    assert(area.anchor.y == area.end.y && area.end.x == 5);
    select_tool(MODE_QUICK_BUILD, CLONE_SELECTION);
    assert(drag(32, 32, 120, 100, 1));
    command(PABOX_PLACE_CONFIRM);
    assert(!area.visible && has_clone_blueprint(blueprint));
    assert(drag(64, 64, 224, 96, 1));
    assert(has_preview && !area.visible && preview.x == 7.5f);
    select_tool(MODE_QUICK_BUILD, 1);
    assert(drag(32, 32, 256, 160, 1) && preview.x == 8.5f && !area.visible);
    command(PABOX_PLACE_CONFIRM);
    assert(click.confirm && click.phase == CLICK_PRESS);
    finish_input();
    assert(has_preview && submitted && preview.x == 8.5f && preview.y == 5.5f);
    assert(!(shared.placement_status & PABOX_PLACE_CAN_CONFIRM));
    command(PABOX_PLACE_CONFIRM);
    assert(click.phase == CLICK_IDLE);
    test_staff();
    test_room_palette();
    test_clear_rooms();
    test_management();
    return 0;
}
