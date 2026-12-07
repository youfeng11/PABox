#ifndef PABOX_GAME_PLACEMENT_H
#define PABOX_GAME_PLACEMENT_H

#include "game_touch_wire.h"

typedef struct { float x, y; } Position;
typedef Position (*ScreenToWorld)(void *, int, int);

void initialize_placement(GameTouchState *state, ScreenToWorld screen_to_world);
_Bool is_game_menu_at(int x, int y);
void scroll_game_menu(int x, int y, int steps);
void observe_placement_input(const void *event);
int poll_placement(void *event, unsigned char *interface, unsigned char *world);
void finish_placement_frame(unsigned char *interface, unsigned char *world, const unsigned char *working_clone);

#endif
