#include "game_placement.h"

extern void *dlsym(void *handle, const char *symbol);

enum {
    MODE = 0x70,
    MATERIAL = 0x74,
    MATERIAL_CATEGORY = 0x78,
    DRAW_MODE = 0x84,
    OBJECT_RECTANGLE = 0x149,
    MODE_CONSTRUCTION = 1,
    MODE_WALLS_AND_DOORS = 2,
    MODE_FLOORING = 3,
    MODE_ROOMS = 4,
    MODE_OBJECTS = 5,
    MODE_UTILITIES = 7,
    MODE_QUICK_BUILD = 11,
    MODE_PLANNING = 12,
    MODE_DEMOLITION = 25,
    CATEGORY_DOOR = 2,
    CATEGORY_BUILDING_MATERIAL = 3,
    AREA_HANDLE_RADIUS = 20,
    CLONE_SELECTION = -3,
    WORLD_CONSTRUCTION = 0x1370,
    CLONE_WIDTH = 0x68,
    CLONE_HEIGHT = 0x64,
    CAMERA_SCALE = 0x2c,
    WORLD_WIDTH = 0x60,
    WORLD_HEIGHT = 0x64,
    WINDOW_WIDTH = 0x20,
    WINDOW_HEIGHT = 0x24,
    WINDOW_SCALE_X = 0x34,
    WINDOW_SCALE_Y = 0x38,
    MOUSE_X = 0x154,
    MOUSE_Y = 0x158,
    MOUSE_WHEEL_DELTA = 0x168,
    INPUT_MOUSE_WHEEL = 4,
    SDL_KEY_DOWN = 0x300,
    SDL_MOUSE_MOVE = 0x400,
    SDL_MOUSE_DOWN = 0x401,
    SDL_MOUSE_UP = 0x402,
    SDL_LEFT_BUTTON = 1,
};

typedef _Bool (*WindowAt)(void *, int, int, int);
typedef _Bool (*SpecialAt)(float, float);
typedef const unsigned char *(*GetObject)(int);
typedef _Bool (*ObjectPredicate)(int);
typedef void (*InputEventConstructor)(void *, int, int, int, int);
typedef void (*MouseWheel)(void *, void *);
typedef void (*SetCloneSource)(void *, int, int, int, int, _Bool, _Bool);
typedef void (*CommitCloneSource)(void *);

typedef struct { int x, y; } ScreenPoint;
typedef struct { int x, y; } Tile;
typedef enum { BUILD_NONE, BUILD_RECTANGLE, BUILD_LINE } BuildTool;
typedef struct {
    _Bool visible;
    Tile anchor, end;
} BuildArea;
typedef struct {
    const unsigned char *world;
    int mode, category, material;
} Selection;

typedef enum {
    CLICK_IDLE, CLICK_POSITION, CLICK_PRESS, CLICK_DOWN_SENT,
    CLICK_DRAG, CLICK_MOVED, CLICK_RELEASE, CLICK_UP_SENT
} ClickPhase;
typedef struct {
    ClickPhase phase;
    ScreenPoint screen, end;
    _Bool confirm, drag, area;
} Click;

typedef struct {
    uint32_t type, timestamp, window, device;
    uint8_t button, state, clicks, padding;
    int32_t x, y;
} MouseEvent;

typedef struct {
    uint32_t type, timestamp, window, device, buttons;
    int32_t x, y, relative_x, relative_y;
} MouseMotionEvent;

static GameTouchState *touch_state;
static ScreenToWorld screen_to_world;
static WindowAt window_at;
static SpecialAt special_at;
static InputEventConstructor make_input_event;
static MouseWheel handle_mouse_wheel;
static SetCloneSource set_clone_source;
static CommitCloneSource commit_clone_source;
static GetObject get_object;
static ObjectPredicate is_bridge, is_stepping_stones;
static ObjectPredicate can_object_rotate, is_pipe, is_cable;
static unsigned char **input_manager, **dialog_manager, **window_manager;
static Selection selected;
static _Bool has_preview;
static Position preview;
static ScreenPoint original_cursor;
static Click click;
static BuildArea area;

static int int_at(const unsigned char *object, size_t offset) {
    return *(const int *)(object + offset);
}

static void set_mouse(ScreenPoint point) {
    *(int *)(*input_manager + MOUSE_X) = point.x;
    *(int *)(*input_manager + MOUSE_Y) = point.y;
}

static void clear_preview(void) {
    if (has_preview && input_manager && *input_manager) set_mouse(original_cursor);
    has_preview = 0;
    area.visible = 0;
}

void initialize_placement(GameTouchState *state, ScreenToWorld transform) {
    screen_to_world = transform;
    window_at = (WindowAt)dlsym(NULL, "_ZN13DialogManager21IsWindowUnderPositionEiii");
    make_input_event = (InputEventConstructor)dlsym(NULL, "_ZN10InputEventC1Eiiii");
    handle_mouse_wheel = (MouseWheel)dlsym(NULL, "_ZN13DialogManager16HandleMouseWheelEP10InputEvent");
    set_clone_source = (SetCloneSource)dlsym(NULL, "_ZN18ConstructionSystem20Propose_SetCloneZoneEiiiibb");
    commit_clone_source = (CommitCloneSource)dlsym(NULL, "_ZN18ConstructionSystem21CommitCloneRoomSourceEv");
    special_at = (SpecialAt)dlsym(NULL, "_ZN12BuildToolbar23IsPointInSpecialButtonsEff");
    get_object = (GetObject)dlsym(NULL, "_ZN15MaterialLibrary9GetObjectEi");
    is_bridge = (ObjectPredicate)dlsym(NULL, "_ZN11WorldObject8IsBridgeEi");
    is_stepping_stones = (ObjectPredicate)dlsym(NULL, "_ZN11WorldObject16IsSteppingStonesEi");
    can_object_rotate = (ObjectPredicate)dlsym(NULL, "_ZN11WorldObject15CanObjectRotateEi");
    is_pipe = (ObjectPredicate)dlsym(NULL, "_ZN11WorldObject6IsPipeEi");
    is_cable = (ObjectPredicate)dlsym(NULL, "_ZN11WorldObject7IsCableEi");
    input_manager = (unsigned char **)dlsym(NULL, "g_inputManager");
    dialog_manager = (unsigned char **)dlsym(NULL, "g_dialogManager");
    window_manager = (unsigned char **)dlsym(NULL, "g_windowManager");
    if (screen_to_world && window_at && special_at && get_object && is_bridge &&
        is_stepping_stones && input_manager && dialog_manager && window_manager) {
        touch_state = state;
    }
}

static void update_selection(const unsigned char *interface, const unsigned char *world) {
    const Selection now = !interface || !world ? (Selection){0} : (Selection){
        world, int_at(interface, MODE), int_at(interface, MATERIAL_CATEGORY), int_at(interface, MATERIAL)
    };
    if (now.world != selected.world || now.mode != selected.mode ||
        now.category != selected.category || now.material != selected.material) {
        clear_preview();
        selected = now;
    }
}

static _Bool has_clone_blueprint(const unsigned char *clone_blueprint) {
    return clone_blueprint && int_at(clone_blueprint, CLONE_WIDTH) > 0 && int_at(clone_blueprint, CLONE_HEIGHT) > 0;
}

static _Bool clone_tool_selected(void) {
    return selected.mode == MODE_QUICK_BUILD && selected.material == CLONE_SELECTION;
}

static _Bool can_preview_placement(const unsigned char *clone_blueprint) {
    if (!selected.world) return 0;
    if (selected.mode == MODE_QUICK_BUILD) {
        return selected.material >= 0 || (clone_tool_selected() && has_clone_blueprint(clone_blueprint));
    }
    if (selected.material < 0 || (selected.mode != MODE_OBJECTS &&
        (selected.mode != MODE_WALLS_AND_DOORS || selected.category != CATEGORY_DOOR))) return 0;
    // The desktop object tool treats these as special or area-based construction.
    if (selected.material == 0x14c || selected.material == 0x150 ||
        is_bridge(selected.material) || is_stepping_stones(selected.material)) return 0;
    const unsigned char *object = get_object(selected.material);
    return object && !object[OBJECT_RECTANGLE];
}

static _Bool point_in_window(ScreenPoint point) {
    return window_manager && *window_manager && point.x >= 0 && point.y >= 0 &&
        point.x < int_at(*window_manager, WINDOW_WIDTH) &&
        point.y < int_at(*window_manager, WINDOW_HEIGHT);
}

_Bool is_game_menu_at(int x, int y) {
    return window_at && special_at && dialog_manager && *dialog_manager &&
        point_in_window((ScreenPoint){x, y}) &&
        (!window_at(*dialog_manager, -1, x, y) || special_at(x, y));
}

static _Bool over_map(ScreenPoint point) {
    return point_in_window(point) && !is_game_menu_at(point.x, point.y);
}

void scroll_game_menu(int x, int y, int steps) {
    if (!make_input_event || !handle_mouse_wheel || !input_manager || !*input_manager ||
        !is_game_menu_at(x, y)) return;

    const ScreenPoint original = {int_at(*input_manager, MOUSE_X), int_at(*input_manager, MOUSE_Y)};
    int *wheel = (int *)(*input_manager + MOUSE_WHEEL_DELTA);
    const int previous_wheel = *wheel;
    uint64_t event[8] = {0};
    make_input_event(event, INPUT_MOUSE_WHEEL, -1, x, y);
    set_mouse((ScreenPoint){x, y});
    *wheel = steps;
    // Dispatch only to the dialogs so this swipe cannot also zoom the world.
    handle_mouse_wheel(*dialog_manager, event);
    *wheel = previous_wheel;
    set_mouse(original);
}

static BuildTool build_tool(void) {
    if (!selected.world) return BUILD_NONE;
    if (clone_tool_selected()) return set_clone_source && commit_clone_source ? BUILD_RECTANGLE : BUILD_NONE;
    if (selected.material < 0) return BUILD_NONE;
    switch (selected.mode) {
        case MODE_CONSTRUCTION:
        case MODE_DEMOLITION:
        case MODE_ROOMS:
            return BUILD_RECTANGLE;
        case MODE_WALLS_AND_DOORS:
            return selected.category == CATEGORY_BUILDING_MATERIAL ? BUILD_LINE : BUILD_NONE;
        case MODE_FLOORING:
            return selected.category == CATEGORY_BUILDING_MATERIAL ? BUILD_RECTANGLE : BUILD_NONE;
        case MODE_UTILITIES:
            return is_pipe && is_cable && (is_pipe(selected.material) || is_cable(selected.material))
                ? BUILD_LINE : BUILD_NONE;
        default:
            return BUILD_NONE;
    }
}

static int screen_coordinate(float value) {
    if (value < -32767) return -32767;
    if (value > 32767) return 32767;
    return (int)(value + (value < 0 ? -0.5f : 0.5f));
}

static ScreenPoint world_on_screen(unsigned char *interface, Position point) {
    const Position origin = screen_to_world(interface, 0, 0);
    const float scale = *(const float *)(interface + CAMERA_SCALE);
    if (!(scale > 0)) return (ScreenPoint){-1, -1};
    return (ScreenPoint){
        screen_coordinate((point.x - origin.x) / scale),
        screen_coordinate((point.y - origin.y) / scale),
    };
}

static ScreenPoint tile_on_screen(unsigned char *interface, Tile tile) {
    return world_on_screen(interface, (Position){tile.x + 0.5f, tile.y + 0.5f});
}

static _Bool tile_at(unsigned char *interface, ScreenPoint point, Tile *tile) {
    if (!over_map(point)) return 0;
    const Position p = screen_to_world(interface, point.x, point.y);
    if (!(p.x >= 0 && p.y >= 0 &&
          p.x < int_at(selected.world, WORLD_WIDTH) && p.y < int_at(selected.world, WORLD_HEIGHT))) return 0;
    *tile = (Tile){(int)p.x, (int)p.y};
    return 1;
}

static int min_tile(int a, int b) { return a < b ? a : b; }
static int max_tile(int a, int b) { return a > b ? a : b; }

static Tile resize_anchor(unsigned char *interface, ScreenPoint touch, Tile fallback) {
    if (!area.visible) return fallback;
    const Tile low = {min_tile(area.anchor.x, area.end.x), min_tile(area.anchor.y, area.end.y)};
    const Tile high = {max_tile(area.anchor.x, area.end.x), max_tile(area.anchor.y, area.end.y)};
    const Tile corners[] = {low, {high.x, low.y}, high, {low.x, high.y}};
    int best = AREA_HANDLE_RADIUS * AREA_HANDLE_RADIUS;
    for (unsigned i = 0; i < 4; i++) {
        const Position edge = {
            corners[i].x + (i == 1 || i == 2), corners[i].y + (i == 2 || i == 3),
        };
        const ScreenPoint point = world_on_screen(interface, edge);
        const int dx = point.x - touch.x;
        const int dy = point.y - touch.y;
        if (dx < -AREA_HANDLE_RADIUS || dx > AREA_HANDLE_RADIUS ||
            dy < -AREA_HANDLE_RADIUS || dy > AREA_HANDLE_RADIUS) continue;
        const int distance = dx * dx + dy * dy;
        if (distance < best) {
            best = distance;
            fallback = corners[(i + 2) % 4];
        }
    }
    return fallback;
}

_Bool update_build_area(unsigned char *interface, unsigned char *world, const TouchDrag *drag, _Bool begins) {
    if (!touch_state || !*input_manager || !interface || !world || click.phase != CLICK_IDLE) return 0;
    update_selection(interface, world);
    const BuildTool tool = build_tool();
    if (tool == BUILD_NONE || int_at(interface, DRAW_MODE)) return 0;

    if (begins) {
        Tile start;
        const ScreenPoint down = {drag->x, drag->y};
        if (!tile_at(interface, down, &start)) return 0;
        if (has_preview) clear_preview();
        area.anchor = resize_anchor(interface, down, start);
        area.end = start;
        area.visible = 1;
    } else if (!area.visible) {
        return 0;
    }

    Tile end;
    if (tile_at(interface, (ScreenPoint){drag->end_x, drag->end_y}, &end)) {
        area.end = end;
    }
    if (tool == BUILD_LINE) {
        const int dx = max_tile(area.end.x, area.anchor.x) - min_tile(area.end.x, area.anchor.x);
        const int dy = max_tile(area.end.y, area.anchor.y) - min_tile(area.end.y, area.anchor.y);
        if (dx >= dy) area.end.y = area.anchor.y;
        else area.end.x = area.anchor.x;
    }
    return 1;
}

static void publish_area(unsigned char *interface) {
    uint64_t corners = 0;
    uint32_t size = 0;
    if (area.visible) {
        const int left = min_tile(area.anchor.x, area.end.x);
        const int top = min_tile(area.anchor.y, area.end.y);
        const int right = max_tile(area.anchor.x, area.end.x) + 1;
        const int bottom = max_tile(area.anchor.y, area.end.y) + 1;
        const ScreenPoint start = world_on_screen(interface, (Position){left, top});
        const ScreenPoint end = world_on_screen(interface, (Position){right, bottom});
        // Keep a valid subpixel tile visible when zoomed far out.
        corners = ((uint64_t)(uint16_t)start.x << 48) | ((uint64_t)(uint16_t)start.y << 32) |
            ((uint64_t)(uint16_t)max_tile(start.x + 1, end.x) << 16) | (uint16_t)max_tile(start.y + 1, end.y);
        size = ((uint32_t)(right - left) << 16) | (uint16_t)(bottom - top);
    }
    __atomic_store_n(&touch_state->area_size, size, __ATOMIC_RELAXED);
    __atomic_store_n(&touch_state->area_bounds, corners, __ATOMIC_RELEASE);
}

static int emit_motion(void *event, ScreenPoint point, _Bool dragging) {
    const float scale_x = *(const float *)(*window_manager + WINDOW_SCALE_X);
    const float scale_y = *(const float *)(*window_manager + WINDOW_SCALE_Y);
    MouseMotionEvent *motion = event;
    *motion = (MouseMotionEvent){
        .type = SDL_MOUSE_MOVE,
        .buttons = dragging,
        .x = scale_x > 0 ? (int)(point.x / scale_x + 0.5f) : point.x,
        .y = scale_y > 0 ? (int)(point.y / scale_y + 0.5f) : point.y,
    };
    return 1;
}

static int emit_button(void *event, _Bool pressed, ScreenPoint point) {
    // The game's SDL2 input handler reads the current mouse position for button events.
    set_mouse(point);
    MouseEvent *button = event;
    *button = (MouseEvent){
        .type = pressed ? SDL_MOUSE_DOWN : SDL_MOUSE_UP,
        .button = SDL_LEFT_BUTTON,
        .state = pressed,
        .clicks = 1,
        .x = point.x,
        .y = point.y,
    };
    return 1;
}

_Bool area_commit_active(void) {
    return click.area && click.phase != CLICK_IDLE;
}

void observe_placement_input(const void *event) {
    if (!touch_state || !event || click.phase != CLICK_IDLE) return;
    const uint32_t type = *(const uint32_t *)event;
    // Keep the physical pointer at the location of an actual click.
    if (type == SDL_MOUSE_DOWN) {
        has_preview = 0;
        area.visible = 0;
    }
    if (type == SDL_KEY_DOWN && int_at(event, 20) == 27) clear_preview();
}

int poll_placement(void *event, unsigned char *interface, unsigned char *world, const unsigned char *clone_blueprint,
                   int *clone_transform) {
    if (!touch_state || !*input_manager || !*dialog_manager || !*window_manager) return 0;
    if (click.phase == CLICK_PRESS) {
        click.phase = CLICK_DOWN_SENT;
        return emit_button(event, 1, click.screen);
    }
    if (click.phase == CLICK_DRAG) {
        click.phase = CLICK_MOVED;
        set_mouse(click.end);
        return emit_motion(event, click.end, 1);
    }
    if (click.phase == CLICK_RELEASE) {
        click.phase = CLICK_UP_SENT;
        return emit_button(event, 0, click.drag ? click.end : click.screen);
    }
    if (click.phase != CLICK_IDLE) return 0;

    update_selection(interface, world);
    const _Bool active = can_preview_placement(clone_blueprint);
    const BuildTool tool = build_tool();
    const uint64_t command = __atomic_exchange_n(&touch_state->pending_placement, 0, __ATOMIC_ACQUIRE);
    const unsigned action = command >> 32;
    if (action == PABOX_PLACE_CANCEL) {
        clear_preview();
    } else if (action == PABOX_PLACE_TAP) {
        const ScreenPoint point = {(uint16_t)(command >> 16), (uint16_t)command};
        if (active && over_map(point)) {
            if (int_at(interface, DRAW_MODE)) return 0;
            const Position world_point = screen_to_world(interface, point.x, point.y);
            if (world_point.x >= 0 && world_point.y >= 0 &&
                world_point.x < int_at(world, WORLD_WIDTH) && world_point.y < int_at(world, WORLD_HEIGHT)) {
                if (!has_preview) {
                    original_cursor = (ScreenPoint){int_at(*input_manager, MOUSE_X), int_at(*input_manager, MOUSE_Y)};
                }
                preview = (Position){(int)world_point.x + 0.5f, (int)world_point.y + 0.5f};
                has_preview = 1;
                area.visible = 0;
            }
        } else if (tool != BUILD_NONE && over_map(point)) {
            Tile tile;
            if (!int_at(interface, DRAW_MODE) && tile_at(interface, point, &tile)) {
                area = (BuildArea){1, tile, tile};
            }
        } else {
            clear_preview();
            // The icon canvas resolves the hovered item during the render before a button press.
            click = (Click){.phase = CLICK_POSITION, .screen = point};
            return emit_motion(event, point, 0);
        }
    } else if (action == PABOX_PLACE_CONFIRM && tool != BUILD_NONE && area.visible) {
        const ScreenPoint start = tile_on_screen(interface, area.anchor);
        const ScreenPoint end = tile_on_screen(interface, area.end);
        if (over_map(start) && over_map(end) && !int_at(interface, DRAW_MODE)) {
            if (clone_tool_selected()) {
                // Use the native clone-source workflow to populate the working blueprint.
                const int left = min_tile(area.anchor.x, area.end.x);
                const int top = min_tile(area.anchor.y, area.end.y);
                const int width = max_tile(area.anchor.x, area.end.x) - left + 1;
                const int height = max_tile(area.anchor.y, area.end.y) - top + 1;
                unsigned char *construction = world + WORLD_CONSTRUCTION;
                if (clone_transform) clone_transform[0] = clone_transform[1] = 0;
                set_clone_source(construction, left, top, width, height, 0, 0);
                commit_clone_source(construction);
                clear_preview();
                return 0;
            }
            original_cursor = (ScreenPoint){int_at(*input_manager, MOUSE_X), int_at(*input_manager, MOUSE_Y)};
            click = (Click){
                .phase = CLICK_POSITION, .screen = start, .end = end,
                .confirm = 1, .drag = start.x != end.x || start.y != end.y, .area = 1,
            };
            return emit_motion(event, start, 0);
        }
    } else if (action == PABOX_PLACE_CONFIRM && active && has_preview) {
        const ScreenPoint point = world_on_screen(interface, preview);
        if (over_map(point) && !int_at(interface, DRAW_MODE)) {
            if (selected.mode == MODE_QUICK_BUILD) {
                click = (Click){
                    .phase = CLICK_POSITION, .screen = point, .confirm = 1, .area = 1,
                };
                return emit_motion(event, point, 0);
            }
            click = (Click){.phase = CLICK_DOWN_SENT, .screen = point, .confirm = 1};
            return emit_button(event, 1, point);
        }
    }
    if (active && has_preview) {
        const ScreenPoint point = world_on_screen(interface, preview);
        // The native toolbar masks the ghost while the chosen tile is off screen.
        if (over_map(point)) set_mouse(point);
        else set_mouse((ScreenPoint){int_at(*window_manager, WINDOW_WIDTH) / 2,
                                     int_at(*window_manager, WINDOW_HEIGHT) - 2});
    }
    return 0;
}

static _Bool can_rotate_tool(const unsigned char *interface, const unsigned char *clone_blueprint) {
    const int mode = int_at(interface, MODE);
    const int material = int_at(interface, MATERIAL);
    if (mode == MODE_QUICK_BUILD) {
        return material >= 0 || (material == CLONE_SELECTION && has_clone_blueprint(clone_blueprint));
    }
    if (material < 0) return 0;

    if (mode == MODE_PLANNING) return material == 1;
    const _Bool door_tool = (mode == MODE_WALLS_AND_DOORS || mode == MODE_FLOORING) &&
        int_at(interface, MATERIAL_CATEGORY) == CATEGORY_DOOR;
    if (mode == MODE_FLOORING && !door_tool) {
        // The original drawing tools use R to cycle these flooring orientations or variants.
        return material == 1 || material == 0x62 || material == 0x80 || material == 0x81;
    }
    if (mode == MODE_UTILITIES) {
        return !is_pipe(material) && !is_cable(material) && can_object_rotate(material);
    }
    if (mode != MODE_OBJECTS && !door_tool) return 0;
    return material != 0x14c && material != 0x14e && material != 0x150 &&
        can_object_rotate(material);
}

void finish_placement_frame(unsigned char *interface, unsigned char *world, const unsigned char *clone_blueprint) {
    if (!touch_state || !*input_manager || !*dialog_manager || !*window_manager) return;
    if (click.phase == CLICK_POSITION) click.phase = CLICK_PRESS;
    else if (click.phase == CLICK_DOWN_SENT) click.phase = click.drag ? CLICK_DRAG : CLICK_RELEASE;
    else if (click.phase == CLICK_MOVED) click.phase = CLICK_RELEASE;
    else if (click.phase == CLICK_UP_SENT) {
        if (click.area) set_mouse(original_cursor);
        if (click.confirm) clear_preview();
        click = (Click){0};
    }

    const _Bool rotation_ready = can_object_rotate && is_pipe && is_cable;
    uint8_t status = rotation_ready ? PABOX_ROTATE_READY : 0;
    if (interface && world) {
        if (rotation_ready && can_rotate_tool(interface, clone_blueprint)) status |= PABOX_ROTATE_AVAILABLE;
        const int mode = int_at(interface, MODE);
        if (mode == MODE_OBJECTS || mode == MODE_WALLS_AND_DOORS || mode == MODE_QUICK_BUILD) {
            status |= PABOX_PLACE_TOOLBAR;
        }
    }
    update_selection(interface, world);
    const _Bool area_active = build_tool() != BUILD_NONE;
    const _Bool point_active = can_preview_placement(clone_blueprint);
    if (area_active || point_active) status |= PABOX_PLACE_TOOLBAR | PABOX_PLACE_ARMED;
    if (area_active && area.visible) {
        status |= PABOX_PLACE_PREVIEW | PABOX_AREA_PREVIEW;
        if (selected.mode == MODE_DEMOLITION) status |= PABOX_AREA_REMOVAL;
        if (click.phase == CLICK_IDLE && over_map(tile_on_screen(interface, area.anchor)) &&
            over_map(tile_on_screen(interface, area.end))) {
            status |= PABOX_PLACE_CAN_CONFIRM;
        }
    } else if (point_active && has_preview) {
        status |= PABOX_PLACE_PREVIEW;
        if (click.phase == CLICK_IDLE && over_map(world_on_screen(interface, preview))) {
            status |= PABOX_PLACE_CAN_CONFIRM;
        }
    }
    publish_area(interface);
    __atomic_store_n(&touch_state->placement_status, status, __ATOMIC_RELAXED);
}
