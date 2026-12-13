/* Link-time symbols only. This library is never packaged or executed. */
int __libc_start_main(void) { return 0; }
void *dlopen(void) { return (void *)0; }
void *dlsym(void) { return (void *)0; }
