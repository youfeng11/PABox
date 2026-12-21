#pragma once

int pabox_faccessat(int dir, const char *path, int mode, int flags);
void pabox_prepare_worker_signals(void);
