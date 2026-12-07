#include "game_placement.h"

extern void *dlsym(void *handle, const char *symbol);

enum {
    MODE = 0x70,
    MATERIAL = 0x74,
    MATERIAL_CATEGORY = 0x78,
    DRAW_MODE = 0x84,
    OBJECT_RECTANGLE = 0x149,
    MODE_WALLS_AND_DOORS = 2,
    MODE_FLOORING = 3,
    MODE_OBJECTS = 5,
    MODE_UTILITIES = 7,
    MODE_QUICK_BUILD = 11,
    MODE_PLANNING = 12,
    CATEGORY_DOOR = 2,
    CLONE_SELECTION = -3,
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

typedef struct { int x, y; } ScreenPoint;
typedef struct {
    const unsigned char *world;
    int mode, category, material;
} Selection;

typedef enum { CLICK_IDLE, CLICK_POSITION, CLICK_PRESS, CLICK_DOWN_SENT, CLICK_RELEASE, CLICK_UP_SENT } ClickPhase;
typedef struct {
    ClickPhase phase;
    ScreenPoint screen;
    _Bool confirm;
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
static GetObject get_object;
static ObjectPredicate is_bridge, is_stepping_stones;
static ObjectPredicate can_object_rotate, is_pipe, is_cable;
static unsigned char **input_manager, **dialog_manager, **window_manager;
static Selection selected;
static _Bool has_preview;
static Position preview;
static ScreenPoint original_cursor;
static Click click;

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
}

void initialize_placement(GameTouchState *state, ScreenToWorld transform) {
    screen_to_world = transform;
    window_at = (WindowAt)dlsym(NULL, "_ZN13DialogManager21IsWindowUnderPositionEiii");
    make_input_event = (InputEventConstructor)dlsym(NULL, "_ZN10InputEventC1Eiiii");
    handle_mouse_wheel = (MouseWheel)dlsym(NULL, "_ZN13DialogManager16HandleMouseWheelEP10InputEvent");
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

static _Bool select_single_object(const unsigned char *interface, const unsigned char *world) {
    if (!interface || !world) return 0;
    const Selection now = {
        world, int_at(interface, MODE), int_at(interface, MATERIAL_CATEGORY), int_at(interface, MATERIAL)
    };
    if (now.world != selected.world || now.mode != selected.mode ||
        now.category != selected.category || now.material != selected.material) {
        clear_preview();
        selected = now;
    }
    if (now.material < 0 || (now.mode != MODE_OBJECTS &&
        (now.mode != MODE_WALLS_AND_DOORS || now.category != CATEGORY_DOOR))) return 0;
    // The desktop object tool treats these as special or area-based construction.
    if (now.material == 0x14c || now.material == 0x150 ||
        is_bridge(now.material) || is_stepping_stones(now.material)) return 0;
    const unsigned char *object = get_object(now.material);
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

static ScreenPoint preview_on_screen(unsigned char *interface) {
    const Position origin = screen_to_world(interface, 0, 0);
    const float scale = *(const float *)(interface + CAMERA_SCALE);
    if (!(scale > 0)) return (ScreenPoint){-1, -1};
    return (ScreenPoint){
        (int)((preview.x - origin.x) / scale + 0.5f),
        (int)((preview.y - origin.y) / scale + 0.5f),
    };
}

static int emit_motion(void *event, ScreenPoint point) {
    const float scale_x = *(const float *)(*window_manager + WINDOW_SCALE_X);
    const float scale_y = *(const float *)(*window_manager + WINDOW_SCALE_Y);
    MouseMotionEvent *motion = event;
    *motion = (MouseMotionEvent){
        .type = SDL_MOUSE_MOVE,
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

void observe_placement_input(const void *event) {
    if (!touch_state || !event || click.phase != CLICK_IDLE) return;
    const uint32_t type = *(const uint32_t *)event;
    // Keep the physical pointer at the location of an actual click.
    if (type == SDL_MOUSE_DOWN) has_preview = 0;
    if (type == SDL_KEY_DOWN && int_at(event, 20) == 27) clear_preview();
}

int poll_placement(void *event, unsigned char *interface, unsigned char *world) {
    if (!touch_state || !*input_manager || !*dialog_manager || !*window_manager) return 0;
    if (click.phase == CLICK_PRESS) {
        click.phase = CLICK_DOWN_SENT;
        return emit_button(event, 1, click.screen);
    }
    if (click.phase == CLICK_RELEASE) {
        click.phase = CLICK_UP_SENT;
        return emit_button(event, 0, click.screen);
    }
    if (click.phase != CLICK_IDLE) return 0;

    const _Bool active = select_single_object(interface, world);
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
            }
        } else {
            clear_preview();
            // The icon canvas resolves the hovered item during the render before a button press.
            click = (Click){CLICK_POSITION, point, 0};
            return emit_motion(event, point);
        }
    } else if (action == PABOX_PLACE_CONFIRM && active && has_preview) {
        const ScreenPoint point = preview_on_screen(interface);
        if (over_map(point) && !int_at(interface, DRAW_MODE)) {
            click = (Click){CLICK_DOWN_SENT, point, 1};
            return emit_button(event, 1, point);
        }
    }
    if (active && has_preview) {
        const ScreenPoint point = preview_on_screen(interface);
        // The native toolbar masks the ghost while the chosen tile is off screen.
        if (over_map(point)) set_mouse(point);
        else set_mouse((ScreenPoint){int_at(*window_manager, WINDOW_WIDTH) / 2,
                                     int_at(*window_manager, WINDOW_HEIGHT) - 2});
    }
    return 0;
}

static _Bool can_rotate_tool(const unsigned char *interface, const unsigned char *working_clone) {
    const int mode = int_at(interface, MODE);
    const int material = int_at(interface, MATERIAL);
    if (mode == MODE_QUICK_BUILD) {
        return material >= 0 || (material == CLONE_SELECTION && working_clone &&
               int_at(working_clone, CLONE_WIDTH) > 0 && int_at(working_clone, CLONE_HEIGHT) > 0);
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

void finish_placement_frame(unsigned char *interface, unsigned char *world, const unsigned char *working_clone) {
    if (!touch_state || !*input_manager || !*dialog_manager || !*window_manager) return;
    if (click.phase == CLICK_POSITION) click.phase = CLICK_PRESS;
    else if (click.phase == CLICK_DOWN_SENT) click.phase = CLICK_RELEASE;
    else if (click.phase == CLICK_UP_SENT) {
        if (click.confirm) clear_preview();
        click = (Click){0};
    }

    const _Bool rotation_ready = can_object_rotate && is_pipe && is_cable;
    uint8_t status = rotation_ready ? PABOX_ROTATE_READY : 0;
    if (interface && world) {
        if (rotation_ready && can_rotate_tool(interface, working_clone)) status |= PABOX_ROTATE_AVAILABLE;
        const int mode = int_at(interface, MODE);
        if (mode == MODE_OBJECTS || mode == MODE_WALLS_AND_DOORS) status |= PABOX_PLACE_TOOLBAR;
    }
    if (select_single_object(interface, world)) {
        status |= PABOX_PLACE_ARMED;
        if (has_preview) {
            status |= PABOX_PLACE_PREVIEW;
            if (click.phase == CLICK_IDLE && over_map(preview_on_screen(interface))) {
                status |= PABOX_PLACE_CAN_CONFIRM;
            }
        }
    }
    __atomic_store_n(&touch_state->placement_status, status, __ATOMIC_RELAXED);
}
