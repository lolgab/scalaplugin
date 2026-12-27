---
title: Architecture
section: Reference
order: 1
description: How a Scala Native shared library becomes a plugin: runtime init, host threads, exports, unloading, registration and metadata.
---
# Architecture

## A plugin is a Scala Native shared library

scalino links the plugin with `--native-target dynamic`. The library carries its own Scala Native runtime and GC.

- **Initialization.** The runtime starts when the host loads the library: a constructor on macOS and Linux,
  `DllMain` on Windows. Until scalino builds libraries properly, `scalaplugin_runtime.c` supplies a weak
  `ScalaNativeInit` and, on Linux, the constructor. See [upstream work](upstream.md).
- **Host threads.** The host calls in from threads it owns: the audio thread, the UI thread and worker threads.
  scalino's Scala Native adopts such threads automatically at each `@exported` function and C callback, so no
  explicit attach is needed. Outside those calls a host thread is "unmanaged", and the GC does not wait for it.
- **Exports.** The library exports only the format entry points: `GetPluginFactory`, `ModuleEntry`/`ModuleExit`,
  `bundleEntry`/`bundleExit`, `InitDll`/`ExitDll` and `lv2_descriptor`. On Linux this uses a version script plus
  `-Bsymbolic`; on macOS it uses `-exported_symbols_list`. The runtime's own symbols, such as `_Unwind_*` and
  `main`, stay hidden, so two Scala plugins, or a plugin and the host, never bind to each other's symbols.
- **Unloading.** The runtime cannot be torn down: it leaves GC threads, thread-exit callbacks and signal or
  exception handlers behind. So the library pins itself as soon as the runtime starts, and again at the first
  entry call: `RTLD_NODELETE`, or `GET_MODULE_HANDLE_EX_FLAG_PIN` on Windows. When the host unloads the library,
  it stays mapped. Without the pin, Windows crashes at process exit, because `ExitProcess` calls the runtime's
  FLS callback in unmapped code.
- **One binary, both formats.** The same library serves VST3 and LV2. The bundler copies it into each bundle.

## Registration

The library cannot reference user code, so the plugin defines one export:

```scala
object Plugins extends PluginLibrary(Gain.descriptor, Other.descriptor):
  @exported("scalaplugin_init") def init(): Unit = install()
```

- `Registry.plugins` calls `scalaplugin_init` once, the first time a format entry point needs the list.
- The `main` that `PluginLibrary` provides turns the same sources into the **metadata tool**. The bundler links the project as a host executable,
  and running `metadata lv2 <dir> binary=x.so` writes the LV2 Turtle files. In the same way,
  `metadata vst3-moduleinfo <dir>` writes `moduleinfo.json`.

This lets the static metadata (ports, parameters, class ids) come from the code itself, even for cross-compiled
targets that cannot run on the build machine.

## The API (`modules/core`)

- **`PluginInfo`** holds the static description: id, name, vendor, category, buses and MIDI. From the id it
  derives the VST3 class id (MD5) and the LV2 URI. Ids must never change after release.
- **`AudioPlugin`** is one instance. Parameters are declared as fields with `param(...)`. The lifecycle methods
  are `prepare` / `process` / `reset` / `releaseResources`, plus `latencySamples`, `tailSamples`, extra state and
  `createEditor`.
- **Parameters** are `FloatParam` (linear, skewed or logarithmic), `IntParam`, `BoolParam` (one may be the bypass)
  and `ChoiceParam`. `Preset`s set some of them by id.
  Each stores its plain value atomically, so the host, the UI and the audio thread share it without locks.
  - The string id becomes the LV2 port symbol.
  - Its 31-bit FNV hash becomes the VST3 `ParamID`. A hash collision is reported when the plugin is constructed.
- **`AudioBuffer`** holds the channels per bus as `Channel`s (a value class over the host's `Ptr[Float]`) and is
  filled by the wrapper for each block. It may be in place. Optional side-chain buses report whether they are
  connected.
- **`Events`** is a preallocated pool of `Event`s, kept sorted by time. It carries notes, MIDI channel messages and
  sample-accurate parameter changes. Before `process` runs, every parameter already holds its last value for the
  block.
- **`Transport`** carries tempo, time signature, positions in samples and quarter notes, bar start, loop, and the
  play and record state. Values the host may omit are `OptDouble`/`OptLong` (opaque types with a sentinel) or
  `Option`s replaced only when they change.
- **Real-time idioms.** `Indices`, `inline` `foreach` on `Events`, `OptDouble` and top-level `inline` extensions on
  `Array` make `for` loops and `exists`/`findOrElse`/`minBy` compile to `while` loops, so plugin code reads like
  ordinary Scala and still does not allocate on the audio thread.
- **`scalaplugin.dsp`** has filters (`Biquad`, `Svf`, `OnePole`), `DelayLine`, `Adsr`, `Oscillator` and the
  smoothers.
- **`State`** is one format for VST3 and LV2. Parameters are stored by id, so renaming or reordering parameters
  keeps old projects loading. The plugin's extra bytes are versioned.
- **`Editor`** is created per open. It gets a `ParentWindow` (NSView, HWND or X11 window), a scale factor and, on
  Linux, an `EditorLoop` when the host drives the event loop (VST3 `IRunLoop`).

## VST3 (`modules/vst3`)

No C++ is involved: the COM objects are native structs of vtable pointers, and the methods are Scala
`CFuncPtr`s. Offsets and interface ids were checked against the SDK 3.8.1 headers (`Vst3Abi`).

- **Factory.** A static `IPluginFactory3`.
- **Plugin object.** One object implements `IComponent`, `IAudioProcessor`, `IEditController` and
  `IProcessContextRequirements`, the SDK's `SingleComponentEffect` pattern. The host sees processor and
  controller "united".
  - Instances are looked up through a lock-free handle table (`Handles`), which keeps the Scala objects reachable
    for the GC.
- **Process.** Parameter queues become `ParamChange` events and update the parameters. Note on, note off and poly
  pressure become note events, and the `ProcessContext` becomes the `Transport`.
- **Editor.** `IPlugView` and `IPlugViewContentScaleSupport` sit on top of `Editor`. Sizes are converted between
  logical points (macOS) and physical pixels (Windows and Linux). On Linux, `IRunLoop` file descriptors and
  timers are exposed as `EditorLoop`.
- **Interface ids.** The ids follow `INLINE_UID`, using COM byte order on Windows.

## LV2 (`modules/lv2`)

- **Ports:** audio inputs, audio outputs, one control input per parameter, a `latency` output and an optional
  `events_in` atom input (MIDI and `time:Position`).
- **Control values.** A control port's value is applied when it changes, and it is also read in `activate`, so
  smoothers start from the right value.
- **Block size.** Blocks longer than `maxBlockLength` are split.
- **State.** `state:interface` stores the framework state as one `atom:Chunk` property.
- **`urid:map`** is optional. Without it (as in `lv2apply`) a private URID table is used.

## Real time

The GC stops every thread that is inside Scala code. A collection triggered by the UI thread therefore also pauses
the audio thread, for as long as the mark and sweep takes: a few milliseconds with a small heap. The framework keeps
the audio path allocation free, and plugins must do the same (see [processing](processing.md#the-rules-of-the-audio-thread)).

Open questions for later:

- a per-library GC tuning knob (heap size, so collections are rare);
- moving UI work off the GC (scalaui's per-frame allocation rate matters here);
- measuring pause times under a real DAW.
