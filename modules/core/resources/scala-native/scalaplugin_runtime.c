// Runtime support for plugin libraries built with Scala Native.
//
// 1. Workarounds for scalino (see prompts/scalino-shared-libraries.md), until it builds
//    library targets without a main class:
//    - scalino links the library with a main class, so Scala Native generates `main` and
//      no `ScalaNativeInit`. The weak `ScalaNativeInit` below runs that `main` (whose body
//      does nothing without arguments) and then hands the loader thread back to the host,
//      so the GC does not wait for it. A real `ScalaNativeInit` overrides it.
//    - On Linux scalino links the objects lazily (--start-lib), which drops
//      `dylib_init.c`'s constructor; the constructor below runs the initialization.
//    Only in shared libraries (SCALANATIVE_DYLIB). Define SCALAPLUGIN_NO_INIT_WORKAROUND
//    to turn both off.
//
// 2. scalaplugin_pin_self: the Scala Native runtime (GC threads, thread-local destructors,
//    signal handlers) cannot be unloaded, but hosts unload plugin libraries. Pinning keeps
//    the library mapped for the life of the process.

#ifndef _GNU_SOURCE
#define _GNU_SOURCE // dladdr on glibc
#endif
#include <stdio.h>
#include <stdlib.h>

#if defined(SCALANATIVE_DYLIB) && !defined(SCALAPLUGIN_NO_INIT_WORKAROUND)

extern int main(int, char **) __attribute__((weak));
extern void scalanative_GC_set_mutator_thread_state(int);
void scalaplugin_pin_self(void);

__attribute__((weak)) int ScalaNativeInit(void) {
    static char *argv[] = {"scalaplugin", NULL};
    int r = 0;
    if (main != NULL)
        r = main(1, argv);
    scalanative_GC_set_mutator_thread_state(1 /* Unmanaged */);
    // Once the runtime runs, unmapping the library would leave its threads, thread-exit
    // callbacks (FLS on Windows) and exception handlers pointing at freed code.
    scalaplugin_pin_self();
    return r;
}

#if defined(__linux__) || defined(__FreeBSD__)
__attribute__((constructor)) static void scalaplugin_linux_init(void) {
    if (ScalaNativeInit() != 0) {
        fprintf(stderr, "scalaplugin: Scala Native initialization failed\n");
        abort();
    }
}
#endif

#endif // SCALANATIVE_DYLIB && !SCALAPLUGIN_NO_INIT_WORKAROUND

// Defined by the plugin with @exported("scalaplugin_init"); this empty default lets libraries
// and tests that register no plugin link.
__attribute__((weak)) void scalaplugin_init(void) {}

#ifdef _WIN32
#include <windows.h>
void scalaplugin_pin_self(void) {
    HMODULE self;
    GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_PIN,
                       (LPCWSTR)(void *)&scalaplugin_pin_self, &self);
}
#else
#include <dlfcn.h>
void scalaplugin_pin_self(void) {
    Dl_info info;
    if (dladdr((void *)&scalaplugin_pin_self, &info) && info.dli_fname != NULL)
        dlopen(info.dli_fname, RTLD_NOW | RTLD_NOLOAD | RTLD_NODELETE);
}
#endif
