#include "game_escape.h"
extern void *dlsym(void *, const char *);

enum { ESCAPE_MODE = 0x4338, ACTIVE = 8, OBJECT_ID = 0x38, OBJECT_POSITION = 0x48,
       MOUSE_X = 0x154, MOUSE_Y = 0x158, CAMERA_SCALE = 0x2c,
       WINDOW_WIDTH = 0x20, WINDOW_HEIGHT = 0x24, WINDOW_SCALE_X = 0x34, WINDOW_SCALE_Y = 0x38 };
typedef void (*FindTarget)(void *, const Position *, unsigned char **, unsigned char **);
typedef unsigned char *(*GetObject)(void *, const uint64_t *);
typedef int (*RightAction)(void *);
typedef void (*RightClick)(void *, const Position *);
typedef _Bool (*CanAttack)(void *);
typedef _Bool (*IsIntro)(void *);
typedef _Bool (*IsEntity)(int);
typedef _Bool (*TargetPredicate)(const void *);
typedef uint32_t (*Ticks)(void);
static GameTouchState *state;
static ScreenToWorld to_world;
static FindTarget find_target;
static GetObject get_object;
static RightAction right_action;
static RightClick right_click;
static _Bool pending_right_click;
static CanAttack can_attack, can_end_fight, will_surrender;
static IsIntro is_intro;
static IsEntity is_entity;
static TargetPredicate is_dead, is_broken;
static Ticks ticks;
static unsigned char **input, **window;
static unsigned char *selected_world;
static uint64_t selected_id = UINT64_MAX;
static Position selected_point;
/* Nine local probes can each return an entity and an object. Keep IDs, never frame-local pointers. */
typedef struct { uint64_t id; Position point; float distance; } TargetCandidate;
static TargetCandidate candidates[18];
static int candidate_count, selected_index;
static _Bool aimed, menu_drag, needs_motion;
static int scroll_remainder, click_phase, click_x, click_y, click_button;
static uint32_t checked_at;
static int action;
static int motion_x = -1, motion_y = -1;
static uint8_t control_flags;
static uint32_t controls_checked_at;
static _Bool selected_entity, selected_terminal, targets_exhausted;

typedef struct { void *data; int capacity, count; } GameList;
typedef unsigned char *(*Lookup)(void *);
typedef _Bool (*CanMove)(void *, _Bool);
typedef void (*Nearby)(void *, int, int, float, GameList *, int, _Bool);
typedef void (*FreeList)(void *);
typedef _Bool (*FloorPickup)(void *, const Position *);
typedef _Bool (*KnownItem)(void *, const Position *, int *, int *);
typedef void (*StashPositions)(void *, void *, GameList *);
static Lookup active_member, prisoner, inventory;
static CanMove can_move;
static Nearby nearby;
static FreeList release_list;
static FloorPickup pickup;
static KnownItem known_item;
static StashPositions stash_positions;
static int (*equipped_item)(const void *);
static uint32_t floor_checked_at;
static _Bool floor_available;
enum { FLOOR_ITEM = 0xee, KNOWN_ITEMS = 0x38, STASH_OBJECT_LABEL = 11 };


void initialize_escape(GameTouchState *shared, ScreenToWorld transform) {
    state = shared; to_world = transform;
    active_member = (Lookup)dlsym(NULL, "_ZN10EscapeMode20GetActiveSquadMemberEv");
    prisoner = (Lookup)dlsym(NULL, "_ZN11SquadMember11GetPrisonerEv");
    inventory = (Lookup)dlsym(NULL, "_ZN10EscapeMode23GetSquadMemberInventoryEv");
    can_move = (CanMove)dlsym(NULL, "_ZN11SquadMember15CanPrisonerMoveEb");
    nearby = (Nearby)dlsym(NULL, "_ZN5World16GetNearbyObjectsEiifR8FastListI8ObjectIdEib");
    release_list = (FreeList)dlsym(NULL, "_ZdaPv");
    pickup = (FloorPickup)dlsym(NULL, "_ZN9Inventory14PickupOffFloorERK7Vector2");
    known_item = (KnownItem)dlsym(NULL, "_ZN15KnownContraband23CanPickupItemAtPositionERK7Vector2RiS3_");
    stash_positions = (StashPositions)dlsym(NULL, "_ZN15KnownContraband32FindAvailableContrabandPositionsEP11WorldObjectR8FastListI13WorldPositionE");
    equipped_item = (int (*)(const void *))dlsym(NULL, "_ZN9Inventory15GetEquippedItemEv");
    find_target = (FindTarget)dlsym(NULL, "_ZN17AvatarControlMode10FindTargetERK7Vector2RP11WorldObjectS5_");
    get_object = (GetObject)dlsym(NULL, "_ZN5World9GetObjectERK8ObjectId");
    right_action = (RightAction)dlsym(NULL, "_ZN10EscapeMode10GetRMBModeEv");
    right_click = (RightClick)dlsym(NULL, "_ZN10EscapeMode16NotifyRightClickERK7Vector2");
    can_attack = (CanAttack)dlsym(NULL, "_ZN17AvatarControlMode9CanAttackEv");
    can_end_fight = (CanAttack)dlsym(NULL, "_ZN10EscapeMode11CanEndFightEv");
    will_surrender = (CanAttack)dlsym(NULL, "_ZN10EscapeMode13WillSurrenderEv");
    is_intro = (IsIntro)dlsym(NULL, "_ZN10EscapeMode7IsIntroEv");
    is_entity = (IsEntity)dlsym(NULL, "_ZN11WorldObject8IsEntityEi");
    is_dead = (TargetPredicate)dlsym(NULL, "_ZN6Entity6IsDeadEv");
    is_broken = (TargetPredicate)dlsym(NULL, "_ZN11WorldObject8IsBrokenEv");
    ticks = (Ticks)dlsym(NULL, "SDL_GetTicks");
    input = (unsigned char **)dlsym(NULL, "g_inputManager");
    window = (unsigned char **)dlsym(NULL, "g_windowManager");
}
static _Bool ready(unsigned char *world) {
    // The admission sequence draws its Skip button directly, outside DialogManager.
    // Keep ordinary mouse input throughout that sequence instead of turning it into aim commands.
    return state && world && world[ESCAPE_MODE + ACTIVE] && is_intro && !is_intro(world + ESCAPE_MODE) &&
        to_world && find_target && get_object && right_action && right_click && can_attack &&
        is_entity && is_dead && is_broken && ticks && input && *input && window && *window;
}
// Inventory::PickupOffFloor searches around the active prisoner, independently of the
// attack cursor. Use the same object type, search radius and squared distance limit.
static _Bool floor_item(unsigned char *world, _Bool take) {
    if (!active_member || !prisoner || !inventory || !can_move || !pickup || !nearby || !release_list) return 0;
    void *mode = world + ESCAPE_MODE;
    void *member = active_member(mode);
    if (!member) return 0;
    unsigned char *actor = prisoner(member);
    if (!actor) return 0;
    const Position p = *(Position *)(actor + OBJECT_POSITION);
    if (take) {
        if (!can_move(member, 1)) return 0;
        void *bag = inventory(mode);
        return bag && pickup(bag, &p);
    }
    GameList items = {0};
    nearby(world, (int)p.x, (int)p.y, 1.0f, &items, FLOOR_ITEM, 1);
    _Bool found = 0;
    for (int i = 0; i < items.count && !found; i++) {
        const unsigned char *item = get_object(world, (uint64_t *)items.data + i);
        if (!item) continue;
        const Position at = *(const Position *)(item + OBJECT_POSITION);
        const float x = p.x - at.x, y = p.y - at.y;
        found = x * x + y * y < 2.0f;
    }
    if (items.data) release_list(items.data);
    return found && can_move(member, 1);
}

// The same right-click mode retrieves an existing item before trying to stash one.
// The displayed action is only a hint; the original game performs all inventory changes.
static int interaction_label(unsigned char *world, int mode) {
    if ((mode != 1 && mode != 4) || !aimed || !inventory || !known_item) return mode;
    unsigned char *bag = inventory(world + ESCAPE_MODE);
    if (!bag) return mode;
    void *known = *(void **)(bag + KNOWN_ITEMS);
    if (!known) return mode;
    int type = 0, ammo = 0;
    if (known_item(known, &selected_point, &type, &ammo)) return 2;
    if (mode != 1 || selected_entity || selected_id == UINT64_MAX || !equipped_item || equipped_item(bag) <= 0 ||
        !stash_positions || !release_list) return mode;
    void *object = get_object(world, &selected_id);
    if (!object) return mode;
    GameList slots = {0};
    stash_positions(known, object, &slots);
    if (slots.data) release_list(slots.data);
    return slots.count > 0 ? STASH_OBJECT_LABEL : mode;
}

static void reset_target(void) {
    pending_right_click = 0;
    candidate_count = 0; selected_index = -1;
    selected_entity = selected_terminal = targets_exhausted = 0;
    aimed = 0; selected_id = UINT64_MAX; action = 0; checked_at = 0; needs_motion = 0; motion_x = motion_y = -1;
}
static void exhaust_targets(void) {
    reset_target();
    targets_exhausted = 1;
}
static _Bool terminal_target(const unsigned char *object, _Bool entity) {
    return entity ? is_dead(object) : is_broken(object);
}
static void set_mouse(int x, int y) {
    *(int *)(*input + MOUSE_X) = x; *(int *)(*input + MOUSE_Y) = y;
}
static _Bool point_on_screen(unsigned char *interface, Position point, int *x, int *y) {
    const float scale = *(const float *)(interface + CAMERA_SCALE);
    if (!(scale > 0)) return 0;
    const Position origin = to_world(interface, 0, 0);
    const float sx = (point.x - origin.x) / scale;
    const float sy = (point.y - origin.y) / scale;
    if (!(sx >= 0 && sy >= 0 && sx < *(int *)(*window + WINDOW_WIDTH) &&
          sy < *(int *)(*window + WINDOW_HEIGHT))) return 0;
    *x = (int)(sx + 0.5f); *y = (int)(sy + 0.5f); return 1;
}
static _Bool screen_point(unsigned char *interface, int *x, int *y) {
    return point_on_screen(interface, selected_point, x, y);
}
static void collect_targets(unsigned char *world, Position origin, float reach) {
    candidate_count = 0;
    const float maximum_distance = reach * reach;
    const int samples = reach > 1.0f ? 9 : 1;
    for (int i = 0; i < samples; i++) {
        const int dx = samples == 1 ? 0 : i % 3 - 1;
        const int dy = samples == 1 ? 0 : i / 3 - 1;
        const Position probe = {origin.x + dx * reach * 0.65f, origin.y + dy * reach * 0.65f};
        unsigned char *entity = NULL, *object = NULL;
        find_target(world + ESCAPE_MODE, &probe, &entity, &object);
        unsigned char *matches[] = {entity, object};
        for (int c = 0; c < 2; c++) {
            const unsigned char *candidate = matches[c];
            if (!candidate) continue;
            const Position point = *(const Position *)(candidate + OBJECT_POSITION);
            const float ox = point.x - origin.x, oy = point.y - origin.y;
            const float distance = ox * ox + oy * oy;
            if (distance > maximum_distance) continue;
            const uint64_t id = *(const uint64_t *)(candidate + OBJECT_ID);
            int found = 0;
            for (int j = 0; j < candidate_count; j++) if (candidates[j].id == id) { found = 1; break; }
            if (found || candidate_count >= 18) continue;
            int slot = candidate_count++;
            while (slot > 0 && candidates[slot - 1].distance > distance) {
                candidates[slot] = candidates[slot - 1];
                slot--;
            }
            candidates[slot] = (TargetCandidate){id, point, distance};
        }
    }
}
static void select_candidate(unsigned char *world, int index) {
    selected_index = index;
    selected_id = candidates[index].id;
    selected_point = candidates[index].point;
    const unsigned char *object = get_object(world, &selected_id);
    selected_entity = object && is_entity(*(const int *)(object + 0x40));
    selected_terminal = object && terminal_target(object, selected_entity);
    aimed = 1;
    targets_exhausted = 0;
    needs_motion = 1;
    checked_at = 0;
}
static void aim_at(unsigned char *interface, unsigned char *world, int x, int y, int radius) {
    reset_target(); selected_world = world;
    selected_point = to_world(interface, x, y);
    float reach = radius * *(const float *)(interface + CAMERA_SCALE);
    if (!(reach > 0)) return;
    if (reach > 2.0f) reach = 2.0f;
    collect_targets(world, selected_point, reach);
    if (candidate_count) select_candidate(world, 0);
    aimed = 1; needs_motion = 1;
    __atomic_store_n(&state->escape_enabled, 1, __ATOMIC_RELAXED);
}
static void cycle_target(unsigned char *world) {
    if (!aimed || candidate_count < 2) return;
    int count = 0, current = -1;
    for (int i = 0; i < candidate_count; i++) {
        const unsigned char *object = get_object(world, &candidates[i].id);
        if (!object) continue;
        candidates[count] = candidates[i];
        candidates[count].point = *(const Position *)(object + OBJECT_POSITION);
        if (candidates[count].id == selected_id) current = count;
        count++;
    }
    candidate_count = count;
    if (!count) { exhaust_targets(); return; }
    select_candidate(world, (current + 1) % count);
}
static void replace_target(unsigned char *interface, unsigned char *world, Position origin, _Bool entity) {
    // Refresh only when the current target becomes invalid. Never turn a defeated person into
    // an automatic attack on nearby furniture, or follow targets outside the visible local area.
    collect_targets(world, origin, 2.0f);
    int count = 0;
    for (int i = 0; i < candidate_count; i++) {
        const unsigned char *object = get_object(world, &candidates[i].id);
        if (!object || is_entity(*(const int *)(object + 0x40)) != entity || terminal_target(object, entity)) continue;
        const Position point = *(const Position *)(object + OBJECT_POSITION);
        int x, y;
        if (!point_on_screen(interface, point, &x, &y)) continue;
        candidates[count] = candidates[i];
        candidates[count++].point = point;
    }
    candidate_count = count;
    pending_right_click = 0;
    if (count) select_candidate(world, 0);
    else exhaust_targets();
}
static void update_target(unsigned char *interface, unsigned char *world) {
    if (selected_id == UINT64_MAX) return;
    const unsigned char *object = get_object(world, &selected_id);
    const _Bool terminal = object && terminal_target(object, selected_entity);
    if (!object || (!selected_terminal && terminal)) {
        const Position origin = object ? *(const Position *)(object + OBJECT_POSITION) : selected_point;
        replace_target(interface, world, origin, selected_entity);
        return;
    }
    selected_point = *(const Position *)(object + OBJECT_POSITION);
    // Explicitly choosing an already-broken object for an interaction keeps that choice.
    selected_terminal = terminal;
}
void drag_escape(unsigned char *interface, unsigned char *world, const TouchDrag *drag, _Bool begins) {
    if (!ready(world) || !interface) return;
    if (begins) { menu_drag = is_game_menu_at(drag->x, drag->y); scroll_remainder = 0; }
    if (menu_drag) {
        reset_target();
        scroll_remainder += drag->dy;
        const int steps = scroll_remainder / (24 * PABOX_PAN_SUBPIXELS);
        scroll_remainder %= 24 * PABOX_PAN_SUBPIXELS;
        if (steps) scroll_game_menu(drag->x, drag->y, steps);
    } else {
        aim_at(interface, world, drag->end_x, drag->end_y, drag->flags >> 8);
    }
}
// The original hover box can be smaller than our touch selection radius. Supply the selected
// object only while the game's own context query/click runs, then restore the desktop hover.
static int selected_action(unsigned char *interface, unsigned char *world, _Bool execute) {
    const Position mouse = *(const Position *)(interface + 0x30);
    const uint64_t object = *(const uint64_t *)(interface + 0xb0);
    if (aimed) {
        *(Position *)(interface + 0x30) = selected_point;
        *(uint64_t *)(interface + 0xb0) = selected_id;
    }
    const int result = right_action(world + ESCAPE_MODE);
    if (execute) right_click(world + ESCAPE_MODE, &selected_point);
    *(Position *)(interface + 0x30) = mouse;
    *(uint64_t *)(interface + 0xb0) = object;
    return result;
}
void observe_escape_input(void *event, unsigned char *interface, unsigned char *world) {
    unsigned char *bytes = event;
    if (state && *(const uint32_t *)event == 0x300 && *(const int32_t *)(bytes + 20) == 27) {
        reset_target();
        __atomic_store_n(&state->escape_enabled, 0, __ATOMIC_RELAXED);
        __atomic_store_n(&state->pending_escape, 0, __ATOMIC_RELAXED);
        __atomic_store_n(&state->escape_feedback, 0, __ATOMIC_RELEASE);
    }
    const uint32_t type = *(const uint32_t *)event;
    if ((type != 0x401 && type != 0x402) || (bytes[16] != 1 && bytes[16] != 3) ||
        !interface || !ready(world) || selected_world != world || !aimed ||
        !__atomic_load_n(&state->escape_enabled, __ATOMIC_RELAXED)) return;
    // X11 button coordinates were sampled before delivery. Resolve the locked object now,
    // before the game handles this event, so a moving target cannot pull the attack backwards.
    update_target(interface, world);
    int x, y;
    if (aimed && screen_point(interface, &x, &y)) {
        const float sx = *(float *)(*window + WINDOW_SCALE_X), sy = *(float *)(*window + WINDOW_SCALE_Y);
        set_mouse(x, y);
        *(int32_t *)(bytes + 20) = sx > 0 ? (int)(x / sx + 0.5f) : x;
        *(int32_t *)(bytes + 24) = sy > 0 ? (int)(y / sy + 0.5f) : y;
    }
    if (type == 0x401 && bytes[16] == 3 && aimed) pending_right_click = 1;
}
static int emit_motion(void *event, int x, int y) {
    const float sx = *(float *)(*window + WINDOW_SCALE_X), sy = *(float *)(*window + WINDOW_SCALE_Y);
    struct Motion { uint32_t type, timestamp, window, device, buttons; int32_t x, y, dx, dy; };
    set_mouse(x, y);
    *(struct Motion *)event = (struct Motion){ .type = 0x400,
        .buttons = ((*input)[0x14a] ? 1u : 0) | ((*input)[0x14b] ? 2u : 0) | ((*input)[0x14c] ? 4u : 0),
        .x = sx > 0 ? (int)(x / sx + 0.5f) : x,
        .y = sy > 0 ? (int)(y / sy + 0.5f) : y };
    return 1;
}
static int emit_button(void *event, _Bool down) {
    const float sx = *(float *)(*window + WINDOW_SCALE_X), sy = *(float *)(*window + WINDOW_SCALE_Y);
    struct MouseEvent { uint32_t type, timestamp, window, device; uint8_t button, down, clicks, pad; int32_t x, y; };
    set_mouse(click_x, click_y);
    *(struct MouseEvent *)event = (struct MouseEvent){ .type = down ? 0x401 : 0x402,
        .button = (uint8_t)click_button, .down = down, .clicks = 1,
        .x = sx > 0 ? (int)(click_x / sx + 0.5f) : click_x,
        .y = sy > 0 ? (int)(click_y / sy + 0.5f) : click_y };
    if (down && click_button == 3 && aimed) pending_right_click = 1;
    click_phase = down ? 2 : 4; return 1;
}
int poll_escape(void *event, unsigned char *interface, unsigned char *world) {
    if (click_phase == 3 && input && *input && window && *window) return emit_button(event, 0);
    if (!ready(world) || !interface) {
        reset_target();
        click_phase = 0;
        if (state) {
            __atomic_store_n(&state->pending_escape, 0, __ATOMIC_RELAXED);
            __atomic_store_n(&state->escape_enabled, 0, __ATOMIC_RELAXED);
        }
        return 0;
    }
    if (selected_world != world) {
        reset_target();
        selected_world = world;
        controls_checked_at = floor_checked_at = 0;
        floor_available = 0;
        click_phase = 0;
    }
    if (click_phase == 1) {
        if (is_game_menu_at(click_x, click_y)) return emit_button(event, 1);
        click_phase = 0; // The dialog closed before the press. Do not click the world behind it.
    }
    if (aimed && __atomic_load_n(&state->escape_enabled, __ATOMIC_RELAXED)) update_target(interface, world);
    if (pending_right_click && aimed && __atomic_load_n(&state->escape_enabled, __ATOMIC_RELAXED)) {
        pending_right_click = 0;
        // Preserve the held-right state for stealing/searching; consume only the click edge.
        (*input)[0x14f] = 0;
        selected_action(interface, world, 1);
        checked_at = floor_checked_at = 0;
    }
    if (click_phase) return 0;
    const uint64_t command = __atomic_exchange_n(&state->pending_escape, 0, __ATOMIC_ACQUIRE);
    if ((command >> 56) == 4) {
        // Resolve the player again at execution time. Do not release or retarget a held attack.
        if (floor_available) floor_item(world, 1);
        floor_available = 0;
        floor_checked_at = checked_at = 0;
    } else if ((command >> 56) == 3) {
        if (__atomic_load_n(&state->escape_enabled, __ATOMIC_RELAXED)) cycle_target(world);
    } else if (command) {
        const int kind = command >> 56, radius = (command >> 32) & 65535;
        const int x = (command >> 16) & 65535, y = command & 65535;
        if (is_game_menu_at(x, y)) {
            reset_target(); click_x = x; click_y = y; click_button = kind == 2 ? 3 : 1;
            // Give the toolbar a frame to update its hovered slot after leaving a locked target.
            floor_checked_at = 0;
            click_phase = 5;
            return emit_motion(event, x, y);
        }
        aim_at(interface, world, x, y, radius);
        // A long press outside the inventory is still a selection, not an interaction.
        // Prefer a nearby container over a person on the same spot.
        if (kind == 2 && selected_entity) {
            for (int i = 1; i < candidate_count; i++) {
                const unsigned char *item = get_object(world, &candidates[i].id);
                if (item && !is_entity(*(const int *)(item + 0x40))) {
                    select_candidate(world, i);
                    break;
                }
            }
        }
    }
    if (!__atomic_load_n(&state->escape_enabled, __ATOMIC_RELAXED)) { reset_target(); return 0; }
    if (aimed) {
        int x, y;
        if (screen_point(interface, &x, &y)) {
            const _Bool moved = motion_x != x || motion_y != y;
            set_mouse(x, y);
            if (needs_motion || moved) {
                needs_motion = 0; motion_x = x; motion_y = y;
                return emit_motion(event, x, y);
            }
        }
    }
    return 0;
}
void finish_escape_frame(unsigned char *interface, unsigned char *world) {
    if (!state) return;
    if (click_phase == 5) click_phase = 1;
    else if (click_phase == 2) click_phase = 3;
    else if (click_phase == 4) click_phase = 0;
    const _Bool supported = ready(world);
    __atomic_store_n(&state->escape_ready, supported, __ATOMIC_RELAXED);
    uint64_t feedback = 0;
    if (!supported) {
        controls_checked_at = floor_checked_at = 0;
        floor_available = 0;
    }
    if (supported && interface) {
        const uint32_t now = ticks();
        if (!floor_checked_at || now - floor_checked_at >= 200) {
            floor_available = floor_item(world, 0);
            floor_checked_at = now;
        }
        if (!controls_checked_at || now - controls_checked_at >= 100) {
            control_flags = (can_attack(world + ESCAPE_MODE) ? 8 : 0) |
                (can_end_fight && can_end_fight(world + ESCAPE_MODE) ? 32 : 0) |
                (will_surrender && will_surrender(world + ESCAPE_MODE) ? 64 : 0);
            controls_checked_at = now;
        }
        const _Bool enabled = __atomic_load_n(&state->escape_enabled, __ATOMIC_RELAXED);
        // Simulation and camera tracking can move after SDL event polling. Publish the
        // target's current position with the frame, rather than its input-phase position.
        if (enabled && aimed) {
            if (selected_world == world) update_target(interface, world);
            else { reset_target(); selected_world = world; }
        }
        if (enabled && (!checked_at || now - checked_at >= 100)) {
            action = interaction_label(world, selected_action(interface, world, 0));
            checked_at = now;
        } else if (!enabled) action = 0;
        int x = 0, y = 0;
        uint16_t flags = 1 | (targets_exhausted ? (control_flags & ~8) | 128 : control_flags) |
            (floor_available ? 256 : 0) |
            (enabled && aimed && candidate_count > 1 ? 16 : 0);
        if (enabled && aimed && screen_point(interface, &x, &y)) flags |= 4 | (selected_id != UINT64_MAX ? 2 : 0);
        feedback = ((uint64_t)flags << 40) | ((uint64_t)(uint8_t)action << 32) |
            ((uint32_t)(uint16_t)x << 16) | (uint16_t)y;
    }
    __atomic_store_n(&state->escape_feedback, feedback, __ATOMIC_RELEASE);
}
