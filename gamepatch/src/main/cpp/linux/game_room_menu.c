#include "game_touch_wire.h"

extern void *dlsym(void *handle, const char *symbol);

// The Jailhouse 1.02 BuildToolbar::Build_Designation and IconBox::AddIcon.
// The icon list and the toolbar's FastList must have identical indices.
enum { ICONS = 0xc8, ICON_COUNT = 0xd4, TOOLBAR_MODE = 0xc0, ROOMS = 4, CLEAR_TAG = 0x5041524d };
typedef struct { int id, category; uint8_t enabled, padding[3]; } IconData;
typedef struct { const void *data; size_t length; unsigned char storage[16]; } GameString;
typedef struct { unsigned char *item; float x, y; uint8_t highlight; } RenderEvent;
typedef struct { uint8_t r, g, b, a; } Colour;
typedef void (*AddIcon)(void *, const GameString *, const GameString *, const GameString *, unsigned);
typedef void (*InsertIcon)(void *, const IconData *, int);
typedef void (*RenderItem)(void *, RenderEvent *);
typedef void (*FillRect)(void *, float, float, float, float, const Colour *);
typedef void (*Triangle)(void *, float, float, float, float, float, float, const Colour *);

static GameTouchState *menu_state;
static AddIcon add_icon;
static InsertIcon insert_icon;
static RenderItem render_item;
static FillRect fill_rect;
static Triangle triangle;
static void **renderer;

void initialize_room_menu(GameTouchState *state) {
    add_icon = (AddIcon)dlsym(NULL, "_ZN7IconBox7AddIconERKNSt7__cxx1112basic_stringIcSt11char_traitsIcESaIcEEERKNS1_IjS2_IjESaIjEEES7_j");
    insert_icon = (InsertIcon)dlsym(NULL, "_ZN8FastListIN12BuildToolbar8IconDataEE14PutDataAtIndexERKS1_i");
    render_item = (RenderItem)dlsym(NULL, "_ZN12DialogWindow11RenderEventEP17DialogRenderEvent");
    fill_rect = (FillRect)dlsym(NULL, "_ZN8Renderer8RectFillEffffRK6Colour");
    triangle = (Triangle)dlsym(NULL, "_ZN14RendererOpenGL8TriangleEffffffRK6Colour");
    renderer = (void **)dlsym(NULL, "g_renderer");
    if (add_icon && insert_icon && render_item && fill_rect && triangle && renderer) menu_state = state;
}

static _Bool enabled(void) {
    return menu_state && __atomic_load_n(&menu_state->room_tool_enabled, __ATOMIC_ACQUIRE) &&
           !menu_state->character_mode;
}

static int prepend_clear_room(unsigned char *toolbar, void *box) {
    if (!enabled() || !box || *(int *)(toolbar + TOOLBAR_MODE) != ROOMS ||
        *(int *)(toolbar + ICON_COUNT) <= 0) return 0;
    const IconData *items = *(const IconData **)(toolbar + ICONS);
    if (!items || items->category != ROOMS) return 0;
    size_t length = 0;
    while (length < 32 && menu_state->room_tool_label[length]) ++length;
    if (!length || length == 32) return 0;
    // Keep a valid zone ID for the engine's list scans. The synthetic cell is
    // identified only by its user tag. Its click never selects this zone.
    const IconData placeholder = items[0];
    const GameString name = {"Icon", 4, {0}}, blank = {"", 0, {0}};
    const GameString label = {menu_state->room_tool_label, length, {0}};
    insert_icon(toolbar + ICONS, &placeholder, 0);
    add_icon(box, &name, &label, &blank, CLEAR_TAG);
    return 1;
}

static void render_clear_room(void *toolbar, RenderEvent *event) {
    const _Bool active = enabled() && menu_state->map_tool == PABOX_CLEAR_ROOMS;
    unsigned char *item = event->item;
    item[0xc8] = enabled();
    if (active) event->highlight = 1;
    // Native frame, hover, caption and clipping. Use the coordinates of this
    // render event, including scrolling, rather than Android screen coordinates.
    render_item(toolbar, event);
    void *r = *renderer;
    if (!r) return;
    const float w = *(float *)(item + 0x20), h = *(float *)(item + 0x24);
    const float d = (w < h ? w : h) * 0.56f;
    const float x = event->x + (w - d) * 0.5f, y = event->y + (h - d) * 0.5f;
    const Colour edge = {255, 234, 210, 255};
    const Colour floor = active ? (Colour){167, 53, 40, 255} : (Colour){64, 66, 66, 255};
    const Colour red = {255, 101, 79, 255};
    fill_rect(r, x, y, d, d, &edge);
    const float t = d * 0.08f;
    fill_rect(r, x + t, y + t, d - 2*t, d - 2*t, &floor);
    // Cross over the room outline. Triangles work even on GLES drivers with 1px lines.
    for (int i = 0; i < 2; ++i) {
        const float l = x + (i ? d : 0), s = i ? -1 : 1;
        const float a = l + s*d*0.18f, b = l + s*d*0.82f;
        const float top = y + d*0.18f, bottom = y + d*0.82f;
        triangle(r, a, top+t, a+s*t, top, b, bottom-t, &red);
        triangle(r, a, top+t, b, bottom-t, b-s*t, bottom, &red);
    }
}

static void click_clear_room(void) {
    if (enabled()) __atomic_store_n(&menu_state->pending_placement,
                                    (uint64_t)PABOX_CLEAR_ROOMS << 32, __ATOMIC_RELEASE);
}

// room_menu.S dispatches the three operations using this fixed guest ABI.
__attribute__((visibility("default")))
const struct {
    int (*insert)(unsigned char *, void *);
    void (*render)(void *, RenderEvent *);
    void (*click)(void);
} pabox_room_menu = {prepend_clear_room, render_clear_room, click_clear_room};
