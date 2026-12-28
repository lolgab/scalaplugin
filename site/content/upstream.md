---
title: Upstream work
section: Project
order: 2
description: The scalino and scalaui changes scalaplugin needs, the workarounds in place until then, and the prompts that describe them.
---
# Upstream work

scalaplugin depends on two sibling projects. Some of what it needs from them is missing, so each gap is written up as a self-contained prompt in `prompts/`, ready to run in a session in that repository. Each prompt holds the reproduction, the cause with file and line, the requested change and the tests. Until a fix lands, scalaplugin uses a workaround, kept isolated and labeled.

## scalino: shared libraries

[`prompts/scalino-shared-libraries.md`](https://github.com/lolgab/scalaplugin/blob/master/prompts/scalino-shared-libraries.md)

| Issue | Workaround here |
|---|---|
| a library target still requires a main class | the plugin's `main` is the metadata tool |
| libraries get no `ScalaNativeInit`, so the runtime never starts | `scalaplugin_runtime.c` defines a weak `ScalaNativeInit` that calls `main`, then marks the loading thread unmanaged; on Linux it also adds the constructor |
| `package` looks for the output under the wrong name | the bundler finds the library in `.scalino-build/<Main>/link/<triple>` |
| Linux lazy linking drops everything, giving a 5 KB `.so` | `-Wl,-u,<symbol>` for each entry point |
| libraries export the runtime's internals (`main`, `_Unwind_*`, …) | a version script on Linux and an exported symbols list on macOS; Windows still exports `scalanative_*` |
| signal handlers report crashes in host code as Scala Native's | none yet |

## scalino: toolchain

[`prompts/scalino-toolchain.md`](https://github.com/lolgab/scalaplugin/blob/master/prompts/scalino-toolchain.md)

| Issue | Workaround here |
|---|---|
| Windows targets need clang 21 or newer on `PATH`, though scalino already downloads llvm-mingw (with that clang) for `ld.lld` | the CI cross job installs Homebrew's LLVM and puts it first on `PATH` |
| `setup-scalino` uses `actions/cache@v4`, which runs on deprecated Node 20 | none: CI shows a warning |

## scalaui: embedded views

[`prompts/scalaui-embedded-view.md`](https://github.com/lolgab/scalaplugin/blob/master/prompts/scalaui-embedded-view.md)

scalaui needs a mode in which the host drives it. In that mode, scalaui creates a child view in a window the host owns (Cocoa, Win32 or X11), runs from the host's idle callbacks or run loop, and leaves process-wide state alone: no `NSApp` setup, no `SetProcessDPIAware`, and unique window class names. That is the base of the `gui` module and of the LV2 UI.
