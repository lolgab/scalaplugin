# scalino: Windows cross builds need no clang 21 on PATH; setup-scalino off Node 20

Context: I'm building an audio plugin framework (VST3, LV2) in Scala Native, in
`../audio-plugins`. Its CI builds every target (`{x86_64,aarch64}` × macOS,
Linux, Windows) from one `macos-15` runner with `setup-scalino`. Two things
needed workarounds there.

## 1. Windows targets fail with the clang on PATH when it is older than 21

On a stock `macos-15` GitHub runner (Apple clang 17, Xcode 16):

```sh
scalino sysroot build x86_64-pc-windows-gnu aarch64-pc-windows-gnu
scalino package <project> --native-target dynamic --native-target-triple x86_64-pc-windows-gnu -o out.dll
```

fails while compiling nativelib's `eh.cpp`:

```
.../sysroots/x86_64-pc-windows-gnu/generic-w64-mingw32/include/c++/v1/__type_traits/integral_constant.h:18:1:
error: attribute '__visibility__' is not supported by '#pragma clang attribute'
   18 | _LIBCPP_BEGIN_NAMESPACE_STD
...
error: '#pragma clang attribute pop' with no matching '#pragma clang attribute push'
```

The README documents it ("The Windows sysroot's libc++ needs clang 21 or
newer ... Point `--native-clang` and `--native-clangpp` at a newer one"), and
my workaround is `brew install llvm` + putting it first on `PATH`
(about a minute per CI run, and every user of a Mac with Xcode 16 hits it
before finding that README line).

But scalino already downloads a clang that fits: for the same build it prints
`no ld.lld on PATH -- fetching one` and `SysrootBuild.hostLld`
(`cli/SysrootBuild.scala`) downloads `llvm-mingw-$LLVM_MINGW_VERSION-ucrt-macos-universal.tar.xz`
(or the `ubuntu-22.04-{x86_64,aarch64}` one on Linux), which contains the clang
that the sysroot's libc++ was shipped with, and extracts only `bin/lld` and
`libLLVM`. On Windows hosts `windowsHostToolchain` already uses llvm-mingw's
clang for everything.

Please:

1. For `*-pc-windows-gnu` targets on macOS and Linux hosts, when neither
   `--native-clang`/`--native-clangpp` nor the `nativeClang`/`nativeClangPP`
   directives are given and the `clang` on `PATH` is older than the version the
   sysroot needs (or missing), use llvm-mingw's `clang`/`clang++` from that
   same tarball. Extract them next to `ld.lld` (they need `lib/clang/<ver>/`,
   the resource dir, and the `libLLVM`/`libclang-cpp` they link). Keep the
   explicit flags and directives winning, and keep the PATH clang when it is new
   enough, so builds that work today do not change compiler.
   - Check the version once per build (`clang --version`), not per file.
   - Mixed builds (`--native-target-triple` with Windows and non-Windows
     triples, or `--targets all` style loops) must pick the compiler per
     target: Apple/Linux targets keep the clang they use today.
2. If you decide against switching compiler automatically, at least fail fast
   with a clear message before compiling ("the x86_64-pc-windows-gnu sysroot
   needs clang >= 21; found Apple clang 17.0.0 at /usr/bin/clang; pass
   --native-clang ..."), instead of the libc++ header errors above.
3. Test: on a `macos-15` runner with no extra LLVM installed, cross-build a
   Scala Native shared library and an executable for both Windows triples.
   Add it to scalino's own CI (it currently installs LLVM 22 from apt.llvm.org
   before its Windows cross steps on Linux, so it never exercises this path).
4. Update the README's "Smaller things" bullet and `docs/index.html`
   (`windows: "... Needs clang 21 or newer"`) to match.

## 2. `setup-scalino` uses `actions/cache@v4`, which runs on Node 20

Every job that uses `lolgab/scalino/setup-scalino@main` gets:

```
Node.js 20 is deprecated. The following actions target Node.js 20 but are being
forced to run on Node.js 24: actions/cache@v4.
```

`setup-scalino/action.yml` line 42 has `uses: actions/cache@v4`
(`runs.using: node20`). The latest release, `actions/cache@v6.1.0`, has
`runs.using: node24`. Please bump it (check the v5 and v6 release notes for
changes to `path`, `key`, `restore-keys` or the save-on-failure behaviour the
action relies on), and grep scalino's own workflows for other Node 20 actions
while there. Verify with one run per OS (Linux, macOS, Windows) that the cache
is still saved and restored under the same key.
