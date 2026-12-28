---
title: Building and bundling
section: Guide
order: 7
description: The bundler, the six targets, the VST3 and LV2 bundle layouts, signing and exported symbols.
---
# Building and bundling

`tools/bundle` builds a plugin project for each target and assembles the bundles. Build it once:

```sh
scalino package tools/bundle -o tools/bundle/bundle
```

## Usage

```sh
tools/bundle/bundle <project dir> --name <Name> [--main-class Plugins] [--targets host|all|<triple,...>]
    [--formats vst3,lv2] [--out dist] [--bundle-id <id>] [--version <v>]
```

| Option | Default | |
|---|---|---|
| `--name` | required | bundle name, e.g. `"Scala Gain"` |
| `--main-class` | `Plugins` | the object extending `PluginLibrary` |
| `--targets` | `host` | `host`, `all`, or a comma-separated list of triples |
| `--formats` | `vst3,lv2` | |
| `--out` | `dist` | output directory |
| `--bundle-id` | the first plugin's id | macOS `CFBundleIdentifier` |
| `--version` | the first plugin's version | macOS bundle version |

## Targets

| Triple | VST3 folder | Binary |
|---|---|---|
| `x86_64-apple-darwin`, `aarch64-apple-darwin` | `MacOS` | one universal Mach-O, ad-hoc signed |
| `x86_64-unknown-linux-gnu` | `x86_64-linux` | `.so`, glibc 2.31+ |
| `aarch64-unknown-linux-gnu` | `aarch64-linux` | `.so`, glibc 2.31+ |
| `x86_64-pc-windows-gnu` | `x86_64-win` | `.vst3` (a DLL) |
| `aarch64-pc-windows-gnu` | `arm64-win` | `.vst3` (a DLL) |

scalino cross-compiles every target from macOS, Linux or Windows, using its own sysroots. `--targets all` on a Mac builds the full matrix in about 20 seconds.

The Windows targets need clang 21 or newer: the Windows sysroot's libc++ headers use `#pragma clang attribute` forms older clangs reject. Apple clang from Xcode 16 is older, so on such a Mac put Homebrew's LLVM first on the `PATH` (`export PATH="$(brew --prefix llvm)/bin:$PATH"`).

## Output

```
dist/Scala Gain.vst3/
  Contents/Info.plist, PkgInfo
  Contents/MacOS/ScalaGain
  Contents/x86_64-win/Scala Gain.vst3
  Contents/arm64-win/Scala Gain.vst3
  Contents/x86_64-linux/Scala Gain.so
  Contents/aarch64-linux/Scala Gain.so
  Contents/Resources/moduleinfo.json
dist/lv2/<triple>/scala-gain.lv2/
  manifest.ttl, plugins.ttl, scala-gain.{dylib,so,dll}
```

- **VST3.** One VST3 bundle serves every OS and architecture. Each host picks its own binary inside it.
- **LV2.** LV2 has no multi-architecture bundles, so there is one per target.
- **One binary.** The same library implements both formats.

## What the bundler does

1. **Metadata.** It links the project as a host executable and runs it as the metadata tool (the `main` that `PluginLibrary` provides):
   - `metadata lv2 <dir> binary=<file>` writes `manifest.ttl` and `plugins.ttl`;
   - `metadata vst3-moduleinfo <dir> name=<Name>` writes `moduleinfo.json`;
   - `list` prints each plugin's id, name, VST3 class id and LV2 URI.
2. **Libraries.** It links the project as a shared library for each target (`scalino package --native-target dynamic`). The library exports only the format entry points (`GetPluginFactory`, `ModuleEntry`/`ModuleExit`, `bundleEntry`/`bundleExit`, `InitDll`/`ExitDll`, `lv2_descriptor`):
   - Linux: a version script and `-Bsymbolic`;
   - macOS: `-exported_symbols_list`.
3. **Universal binary.** On macOS it joins both architectures into a universal binary and signs it ad hoc. For distribution, sign it with a Developer ID and notarize it.
4. **Bundles.** It assembles the bundles.

::: note
Some of these steps work around scalino issues with shared libraries, listed in [upstream work](upstream.md). They go away once scalino is fixed.
:::
