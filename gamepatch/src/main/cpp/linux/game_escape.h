#ifndef PABOX_GAME_ESCAPE_H
#define PABOX_GAME_ESCAPE_H
#include "game_placement.h"
void initialize_escape(GameTouchState *state, ScreenToWorld transform);
void drag_escape(unsigned char *interface, unsigned char *world, const TouchDrag *drag, _Bool begins);
void observe_escape_input(void *event, unsigned char *interface, unsigned char *world);
int poll_escape(void *event, unsigned char *interface, unsigned char *world);
void finish_escape_frame(unsigned char *interface, unsigned char *world);
#endif
