---
title: Platforms
section: Reference
order: 4
description: Which operating systems and architectures are built and tested, and the requirements of each.
---
# Platforms

| Target | Built | Tested |
|---|---|---|
| macOS arm64 | yes | VST3 validator 47/47, lilv, MIDI host with 4 threads |
| macOS x86_64 | yes, in the universal binary | runtime test under Rosetta |
| Linux aarch64 (glibc) | yes | VST3 validator 47/47, lilv, MIDI host with 4 threads (Docker, Debian 12) |
| Linux x86_64 (glibc) | yes | VST3 validator 47/47, lilv, MIDI host with 4 threads (CI and Docker) |
| Windows x86_64 | yes | VST3 validator 47/47 (CI, windows-latest) |
| Windows ARM64 | yes | VST3 validator 47/47 (CI, windows-11-arm) |

CI runs the validator on native runners for all five OS and architecture pairs ([testing](testing.md#ci)).

## Requirements

- **macOS:** the binary is universal and ad-hoc signed. Releases need a Developer ID signature and notarization.
- **Linux:** glibc 2.31 or newer, with X11 for editors. Plugins use glibc rather than musl, because hosts load them into their own glibc process.
- **Windows:** the binaries are built with MinGW. Hosts only see a DLL with the VST3 entry points, so this does not matter to them.

## In a host process

A plugin carries its own Scala Native runtime, which affects the host process:

- **GC threads.** The runtime starts its garbage collector when the library loads.
- **Signal handlers.** Scala Native installs signal handlers on macOS and Linux, for stack overflow and safepoints. A crash in the host can therefore be reported as a Scala Native crash. This is listed in [upstream work](upstream.md).
- **Unloading.** A library is never really unloaded: it pins itself as soon as its runtime starts. Without the pin, Windows crashes at process exit, because the runtime leaves thread-exit callbacks and an exception handler behind.
- **Several plugins.** Each scalaplugin library has its own runtime and exports only its entry points, so two of them in one process should not interfere. This is not tested yet.
