# scalino: make `--native-target dynamic` usable for plugins loaded by a host process

Context: I'm building an audio plugin framework (VST3, LV2) in Scala Native, in
`../audio-plugins`. A plugin is a shared library that a DAW `dlopen`s /
`LoadLibrary`s, calls from its own threads (audio thread, UI thread, worker
threads), and may unload. It must build with scalino for
`{x86_64,aarch64}-apple-darwin` (and `universal2-apple-darwin`),
`{x86_64,aarch64}-unknown-linux-gnu`, `{x86_64,aarch64}-pc-windows-gnu`.

The runtime side already works: `externalThreads.c` adopts foreign threads, and
a test (C host, `dlopen`, 4 pthreads each calling an `@exported` function that
allocates enough to trigger GCs, then `dlclose`) passes on macOS arm64/x86_64
and Linux arm64/x86_64 (Docker, Debian 12) once the bugs below are worked
around. The build side has the bugs below. Repro:

```scala
// Lib.scala
//> using platform native
//> using nativeMultithreading true
import scala.scalanative.unsafe.*
object Lib:
  @exported("spike_add")
  def add(a: CInt, b: CInt): CInt = List.tabulate(b)(_ + a).sum
```

```sh
scalino package Lib.scala --native-target dynamic -o libspike.dylib
```

```c
// t.c: the host
#include <dlfcn.h>
#include <stdio.h>
#include <pthread.h>
typedef int (*F)(int,int);
static F f;
static void* run(void* a){ int s=0; for(int i=0;i<20000;i++) s+=f(i,100); printf("thread %ld sum %d\n",(long)a,s); return 0;}
int main(){ void*h=dlopen("./libspike.dylib",RTLD_NOW|RTLD_LOCAL); if(!h){printf("%s\n",dlerror());return 1;}
 f=(F)dlsym(h,"spike_add"); printf("%d\n",f(1,10)); pthread_t t[4]; for(long i=0;i<4;i++) pthread_create(&t[i],0,run,(void*)i); for(int i=0;i<4;i++) pthread_join(t[i],0);
 dlclose(h); printf("closed\n"); return 0;}
```

## Bugs

1. **A library target still needs a main class.** `scalino package --native-target dynamic`
   (or `//> using nativeTarget library-dynamic`) fails with
   `no entry point found (looked for a compiled public static void main(String[])) -- pass --main-class`
   (`cli/ScalinoCli.scala` `detectMainClass`). Passing `--main-class Lib` with
   no `main` fails in the linker (`Main class 'Lib' does not define a static main method`).
2. **With a main class, the library gets `main` and no `ScalaNativeInit`.** With a
   dummy `def main` and `--main-class Lib`, the link fails:
   `Undefined symbols: "_ScalaNativeInit", referenced from ___scala_native_init in dylib_init.c.o`.
   `src/LinkDriver.scala` always does `.withMainClass(Some(mainClass))`, so
   `Generate` emits `genMain` instead of `genLibraryInit`
   (`codegen/Generate.scala:33`, `entry.fold(genLibraryInit())(genMain(_))`).
   For `libraryDynamic`/`libraryStatic`, use `withMainClass(None)` and take the
   module name from `-o`, `//> using packageName` or the project directory.
   The current workaround (a C file defining `ScalaNativeInit` that calls the
   generated `main` and then `scalanative_GC_set_mutator_thread_state(Unmanaged)`)
   is wrong in subtle ways: `genThreadBootstrap(library = false)` makes the
   loader thread the runtime's internal owner, and without the explicit
   `Unmanaged` the first GC waits forever for the host's loader thread.
3. **`package` looks for the wrong output file.** After a successful library link,
   `scalino: expected linked binary at .scalino-build/Lib/link/Lib, not found`.
   The linker wrote `libLib.dylib`, `libLib.so` or `Lib.dll` (per target, also
   in `link/<triple>/`). `-o` should copy that file. `universal2-apple-darwin`
   already works (it wrote a 2-arch dylib to `-o`), the plain targets don't.
4. **Linux shared libraries are empty.** For `*-unknown-linux-gnu` the link line
   wraps every object in `-Wl,--start-lib ... -Wl,--end-lib`. For an executable
   `main` pulls the objects in; for a shared library nothing does, so the
   `.so` is ~5 KB, exports nothing and has no `NEEDED` entries. The
   `dylib_init.c` constructor is dropped too, so the runtime would never be
   initialized. For library targets link the objects eagerly (no
   `--start-lib`), or at least force every `@exported` symbol, `ScalaNativeInit`
   and `dylib_init.o`. Workaround I use now: `-Wl,-u,<each export>`,
   `-Wl,-u,ScalaNativeInit` and my own `__attribute__((constructor))` on Linux.
   Check musl, FreeBSD and the host (non-cross) Linux link too.
5. **Shared libraries export runtime internals.** Exports seen:
   - Linux `.so`: `main`, all `_Unwind_*`, `__register_frame`,
     `__deregister_frame`, all `unw_*`, `scalanative_*` (54 symbols).
   - macOS `.dylib`: ~4800 symbols (every non-static symbol).
   - Windows `.dll`: `scalanative_*` plus the `@exported` functions.

   In a host process this is dangerous: a plugin exporting `_Unwind_RaiseException`
   can interpose the host's unwinder (C++ exceptions in the host), and two Scala
   Native plugins in one process can bind to each other's runtime symbols. For
   library targets export only the `@exported` functions (and `ScalaNativeInit`):
   a version script with `local: *;` plus `-Bsymbolic` on ELF,
   `-exported_symbols_list` on Mach-O, only `dllexport` of `@exported` on
   PE. I verified that `-Wl,--version-script` + `-Wl,-Bsymbolic` (Linux) and
   `-Wl,-exported_symbols_list` (macOS) give a working library with one export.
   Hide the bundled libunwind/compiler-rt symbols the same way.
6. **x86_64 macOS dylibs are unsigned.** arm64 ones get the linker's ad-hoc
   signature, x86_64 ones `code object is not signed at all`. Apple
   silicon needs a signature only on arm64, but an ad-hoc signature on both
   halves of a universal2 library keeps `codesign --verify` and notarization
   tooling happy. Optional: `--native-codesign <identity>`.

## Things to check and test (add to CI, every OS)

7. The C host test above, for each target: `dlopen`/`LoadLibrary`, calls from 4
   foreign threads that allocate and trigger GC, calls from the loader
   thread, then unload. Run it on macOS, Linux (glibc and musl), and Windows
   x64/arm64. On Windows `ScalaNativeInit` runs inside `DllMain` under the
   loader lock: make sure init creates/joins no threads and loads no DLLs
   there (or defer init to the first guarded call), otherwise `LoadLibrary`
   deadlocks.
8. **Unloading.** Hosts unload plugins (`dlclose`, `FreeLibrary`) and load them
   again. GC threads, TLS destructors (`FlsAlloc` callbacks,
   `pthread_key_create` destructors) and signal handlers that point into the
   unmapped library will crash the host later. Simplest safe default for
   library targets: pin the library at init (`dlopen(self, RTLD_NODELETE)`
   via `dladdr`, `GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_PIN | FROM_ADDRESS)`
   on Windows; macOS cannot unload images with Obj-C metadata anyway). Add a
   flag to opt out if someone implements real teardown.
9. **Signal handlers in a host process.** The library installs SIGSEGV/SIGBUS
   (stack overflow guards) and SIGTRAP (aarch64 safepoint trampoline)
   handlers. They chain to the previous handler, which is good; check that
   they only act on faults in the library's own threads/guard pages and that a
   host's crash reporter installed *after* the library still works. Consider
   a `nativeStackOverflowGuards false` option for libraries. Seen in
   practice: `lv2apply` (lilv) dereferenced NULL in its own `main` after the
   plugin refused to instantiate, and the plugin's handler reported it as its
   own crash (`ScalaNative: Unhandled signal 11, si_addr=0x0 ... at
   stackOverflowHandler ... at main`). Faults in host code should go straight
   to the previous handler (or `SIG_DFL`) without Scala Native's report.
10. Two different Scala Native libraries loaded into one process
    (`RTLD_LOCAL`), both calling into their runtimes from the same foreign
    threads concurrently: must not interfere (TLS, GC, symbol binding).
11. A directive to add exported symbols that are not `@exported` Scala
    functions is not needed, but `//> using nativeLinking` must keep working
    for library targets.

Please fix 1–5 (and 6 if cheap), add the tests in 7 and 10 to CI, and
report what you find for 8 and 9. Document library targets in the README
(a "Shared libraries" section: how to build, what is exported, threading,
unloading).

## Seen on Windows: unloading a library crashes the host at exit

When a host `FreeLibrary`s a Scala Native DLL (the VST3 validator does, after its tests), the runtime leaves
callbacks behind in the process: the FLS callback from `externalThreads.c` (`FlsAlloc(onWindowsThreadExit)`)
and the vectored exception handler. At `ExitProcess`, `ntdll!RtlpFlsDataCleanup` calls the FLS callback in
the unmapped image, the access violation goes to the (also unmapped) vectored handler, and the process dies of
a stack overflow (cdb: `<Unloaded_X.dll>+0x574e90` from `RtlpFlsDataCleanup`, then `RtlpCallVectoredHandlers`
recursing). scalaplugin now pins its library with `GET_MODULE_HANDLE_EX_FLAG_PIN` as soon as the runtime is up.
The runtime should do that itself for library builds (or `FlsFree` and `RemoveVectoredExceptionHandler` on
`DLL_PROCESS_DETACH` when `lpReserved == NULL`, which can only be safe if no runtime thread is left running).
