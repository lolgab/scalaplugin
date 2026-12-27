---
title: Processing audio
section: Guide
order: 3
description: The audio thread rules and the allocation-free idioms, AudioBuffer, buses, Events for notes, MIDI and automation, Transport, bypass, smoothing.
---
# Processing audio

```scala
def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit
```

The host calls `process` once per block, on its audio thread.

## Lifecycle

| Method | When | Thread |
|---|---|---|
| `prepare(sampleRate, maxBlockSize)` | before processing starts, and again when either value changes | main |
| `process(buffer, events, transport)` | each block | audio |
| `reset()` | the host restarts processing; clear delay lines and envelopes | main |
| `releaseResources()` | processing stops | main |

Blocks can be shorter than `maxBlockSize`. LV2 hosts may send longer blocks, and the wrapper splits them for you.

## The rules of the audio thread

Scala Native's garbage collector stops every thread that runs Scala code while it collects, including the audio thread. A collection caused by `process` adds a pause of a few milliseconds, and that pause is an audible dropout. So in `process`:

- **Do not allocate.** No `new`, no `String` building, no `Some`, no tuples, no boxing (generic collections of numbers). Preallocate in `prepare`.
- **Do not block.** No locks, no I/O, no `println`, no waiting on other threads.

This does not mean writing C in Scala. `import scalaplugin.*` brings zero-cost versions of the usual idioms, which compile to `while` loops with no closure:

| Idiom | Compiles to |
|---|---|
| `for i <- buffer.indices do`, `for ch <- buffer.outChannels do`, `for i <- Indices(n) do` | a counting loop ([`Indices`](https://github.com/lolgab/scalaplugin/blob/master/modules/core/src/Indices.scala) is an opaque `Int`) |
| `for e <- events do` | a loop over the preallocated events |
| `for v <- voices do`, `voices.exists(...)`, `voices.count(...)`, `voices.indexWhere(...)` on an `Array` | a loop; these inline versions take precedence over the standard ones |
| `voices.findOrElse(_.isFree)(oldest)`, `voices.minBy(_.age)` | a loop, without the `Option` |
| `transport.tempo.getOrElse(120)`, `for ppq <- transport.ppqPosition do` | a NaN check ([`OptDouble`](#transport)) |
| `buffer.out(ch)(i) *= g` | a load and a store (`Channel` is a value class) |

The lambdas passed to these are inlined, so they can read and update local variables for free. Two things still allocate: a guard in a `for` over an `Array` (`for v <- voices if v.active do`), which goes through the standard `withFilter`, and the standard collection methods that return collections (`map`, `filter`, `find`). Put the condition in the loop body instead.

Everything the framework hands to `process` is allocation free:

- `AudioBuffer`, `Events`, `Transport`;
- `Param.value`, `float`, `int`, `bool` and `selected`;
- everything in [`scalaplugin.dsp`](dsp.md).

::: note
A collection triggered on the UI thread also pauses the audio thread. Keep editors' allocation rate low too.
:::

## AudioBuffer

Channels are `Channel`s: the host's samples, read and written in place with `ch(i)` and `ch(i) = x`, valid for the current block only.

| Call | Returns |
|---|---|
| `frames`, `indices` | samples in this block, and their indices for a `for` |
| `in(ch)`, `out(ch)` | channel `ch` of the main input or output bus |
| `inChannels`, `outChannels` | the main buses' channel indices, for a `for` |
| `input(bus, ch)`, `output(bus, ch)` | any bus |
| `mainInputChannels`, `mainOutputChannels` | channel counts of the main buses |
| `inputBuses`, `outputBuses`, `inputChannels(bus)`, `outputChannels(bus)` | the layout |
| `inputConnected(bus)` | false for an optional bus the host did not connect |
| `copyInputsToOutputs()`, `clearOutputs()`, `clearOutput(bus)` | helpers for pass-through and silence |

Inputs and outputs may share memory (in-place processing). If you read an input sample after writing the output at the same index, read it first, or call `copyInputsToOutputs()` and work on the outputs:

```scala
buffer.copyInputsToOutputs()
for ch <- buffer.outChannels; i <- buffer.indices do
  buffer.out(ch)(i) = filters(ch).process(buffer.out(ch)(i))
```

`Channel.ptr` gives the raw `Ptr[Float]` for C code and `memcpy`.

### Buses

The bus layout is part of `PluginInfo`:

```scala
PluginInfo(..., buses = BusLayout.stereoWithSidechain)   // stereo in, optional stereo side chain, stereo out
PluginInfo(..., buses = BusLayout.StereoInstrument)      // no inputs, stereo out
PluginInfo(..., buses = BusLayout(Seq(Bus("In", 6)), Seq(Bus("Out", 6))))  // 5.1
```

The first input bus and the first output bus are the main ones; the others are auxiliary. Mark a bus `optional = true` when the plugin works without it, as with a side chain. Hosts must use the exact channel counts declared.

## Events

`Events` holds the block's notes, MIDI messages and parameter changes as `Event`s, sorted by sample offset. The `Event` objects are reused from block to block: read them in `process`, do not keep them.

```scala
for e <- events do
  e.kind match
    case EventKind.NoteOn    => noteOn(e.key, e.value)
    case EventKind.NoteOff   => noteOff(e.key)
    case EventKind.PitchBend => bend = e.value
    case _                   => ()
```

That applies every event at the start of the block. To apply each one at its sample, walk the events while rendering:

```scala
var next = 0
for i <- buffer.indices do
  while next < events.size && events(next).time <= i do
    handle(events(next))
    next += 1
  // render sample i
```

`events.foreachBetween(from, until)(f)` visits the events of a sub-block.

| `EventKind` | Fields |
|---|---|
| `NoteOn`, `NoteOff` | `channel`, `key` 0-127, `value` velocity 0..1, `noteId` (-1 when the host gives none) |
| `PolyPressure` | `channel`, `key`, `value` 0..1 |
| `ControlChange` | `channel`, `key` controller number, `value` 0..1 |
| `ChannelPressure` | `channel`, `value` 0..1 |
| `PitchBend` | `channel`, `value` -1..1 |
| `ProgramChange` | `channel`, `key` program |
| `ParamChange` | `param` index into `params`, `value` plain value |

MIDI arrives only when `PluginInfo.midiInput` is true:

- **LV2** delivers every MIDI message.
- **VST3** has no controller events. As JUCE does, the wrapper declares one hidden parameter per channel and controller (CC 0-127, channel pressure, pitch bend: 2080 in all) and names them in `IMidiMapping`. The host turns controllers into changes of those parameters, and the wrapper turns them back into `ControlChange`, `ChannelPressure` and `PitchBend` events at the right sample. Program changes do not reach VST3 plugins.

### Sample-accurate automation

When `process` starts, each parameter already holds its last value for the block, which is enough for most plugins. VST3 hosts also send each change with its sample offset, and those changes appear as `ParamChange` events. Split the block at them for sample-accurate automation. LV2 control ports change only once per block.

## Transport

`Transport` describes the host's playback state for the first sample of the block. Values the host may leave out are optional, without allocating: `OptDouble` and `OptLong` read like an `Option` (`getOrElse`, `foreach`, `map`, `fold`, `isDefined`), and the time signature and loop range are `Option`s that the wrapper only replaces when they change.

| Field | Type |
|---|---|
| `sampleRate`, `playing`, `recording`, `looping` | always set |
| `tempo` (BPM) | `OptDouble` |
| `samplePosition` | `OptLong` |
| `ppqPosition` (quarter notes from the song start), `barStartPpq` | `OptDouble` |
| `timeSignature` | `Option[TimeSignature]` |
| `loop` | `Option[LoopRange]` |

```scala
val bpm = transport.tempo.getOrElse(120)
transport.timeSignature match
  case Some(TimeSignature(n, d)) => ...
  case None                      => ...
```

## Bypass

Declare a bypass parameter and hosts map their bypass button to it (VST3 `kIsBypass`, LV2 `lv2:enabled`):

```scala
val bypass = param(BoolParam.bypass())
```

While it is on, the framework calls `processBypassed` instead of `process`. By default that copies the main inputs to the main outputs and silences the other outputs; override it to keep latency compensation or to let reverb tails ring out. On LV2 the port is called "Enabled" and is the parameter inverted, as the LV2 spec wants; the plugin sees the same parameter either way.

## Smoothing

A jump in gain or cut-off between blocks clicks. The smoothers in `scalaplugin.dsp` ramp parameter values instead:

- `LinearSmoother(rampMs)` reaches the target in a fixed time;
- `ExpSmoother(timeMs)` approaches it like a one-pole filter.

Call `prepare(sampleRate)` and `reset(value)` from `prepare`, set `target` once per block, and call `next()` once per sample. See [DSP](dsp.md) for filters, delays, envelopes and oscillators.

## Latency and tail

- **Latency.** Override `latencySamples` for a plugin with lookahead. When the latency changes, call `host.latencyChanged()`; on LV2 it is reported through the `latency` output port.
- **Tail.** Override `tailSamples` with how long the output rings after the input stops, so hosts keep calling `process`. Use `Int.MaxValue` for a plugin that rings forever.
