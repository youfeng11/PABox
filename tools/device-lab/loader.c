/* The private loader test ends after ELF dependency initialization, before the game's entry. */
#include <unistd.h>
#include "elfloader.h"

int __wrap_emulate(x64emu_t *emu, elfheader_t *header) {
    (void)emu;
    (void)header;
    static const char marker[] = "LAB_GAME_ENTRY_READY\n";
    (void)write(STDERR_FILENO, marker, sizeof(marker) - 1);
    _exit(0);
}
