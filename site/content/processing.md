---
title: Processing audio
section: Guide
order: 3
description: The audio thread rules, AudioBuffer, buses and side chains, Events for notes, MIDI and automation, Transport, smoothing.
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

- **Do not allocate.** No `new`, no closures, no boxing (generic collections of numbers), no `String` building, no `Option`, no tuples. Preallocate arrays in `prepare` and use `while` loops.
- **Do not block.** No locks, no I/O, no `println`, no waiting on other threads.
- **Avoid `match` on boxed values and avoid `for` comprehensions.** `for` loops over ranges allocate closures unless they are inlined.

Everything the framework hands to `process` is allocation free:

- `AudioBuffer`, `Events`, `Transport`;
- `Param.value`, `float`, `int`, `bool` and `selected`;
- the smoothers in `scalaplugin.dsp`.

::: note
A collection triggered on the UI thread also pauses the audio thread. Keep editors' allocation rate low too.
:::

## AudioBuffer

Channels are `Ptr[Float]`, valid for the current block only:

| Call | Returns |
|---|---|
| `frames` | samples in this block |
| `in(ch)`, `out(ch)` | channel `ch` of the main input or output bus |
| `input(bus, ch)`, `output(bus, ch)` | any bus |
| `mainInputChannels`, `mainOutputChannels` | channel counts of the main buses |
| `inputBuses`, `outputBuses`, `inputChannels(bus)`, `outputChannels(bus)` | the layout |
| `inputConnected(bus)` | false for an optional bus the host did not connect |
| `copyInputsToOutputs()`, `clearOutputs()` | helpers for pass-through and silence |

Inputs and outputs may share memory (in-place processing). If you read an input sample after writing the output at the same index, read it first.

### Buses

The bus layout is part of `PluginInfo`:

```scala
PluginInfo(..., buses = BusLayout.stereoWithSidechain)   // stereo in, optional stereo side chain, stereo out
PluginInfo(..., buses = BusLayout.StereoInstrument)      // no inputs, stereo out
PluginInfo(..., buses = BusLayout(Seq(Bus("In", 6)), Seq(Bus("Out", 6))))  // 5.1
```

The first input bus and the first output bus are the main ones; the others are auxiliary. Mark a bus `optional = true` when the plugin works without it, as with a side chain. Hosts must use the exact channel counts declared.

## Events

`Events` holds the block's notes, MIDI messages and parameter changes, sorted by sample offset. Read it with indexes:

```scala
var e = 0
var i = 0
while i < buffer.frames do
  while e < events.size && events.time(e) <= i do
    events.kind(e) match
      case EventKind.NoteOn  => noteOn(events.key(e), events.value(e))
      case EventKind.NoteOff => noteOff(events.key(e))
      case _                 => ()
    e += 1
  // render sample i
  i += 1
```

| Kind | Fields |
|---|---|
| `NoteOn`, `NoteOff` | `channel`, `key` 0-127, `value` velocity 0..1, `noteId` (-1 when the host gives none) |
| `PolyPressure` | `channel`, `key`, `value` 0..1 |
| `ControlChange` | `channel`, `key` controller number, `value` 0..1 |
| `ChannelPressure` | `channel`, `value` 0..1 |
| `PitchBend` | `channel`, `value` -1..1 |
| `ProgramChange` | `channel`, `key` program |
| `ParamChange` | `param` index into `params`, `value` plain value |

Notes arrive only when `PluginInfo.midiInput` is true. On LV2, every MIDI message arrives. On VST3, only notes and poly pressure arrive so far; controllers and pitch bend need `IMidiMapping`, which is on the [roadmap](roadmap.md).

### Sample-accurate automation

When `process` starts, each parameter already holds its last value for the block, which is enough for most plugins. VST3 hosts also send each change with its sample offset, and those changes appear as `ParamChange` events. Split the block at them for sample-accurate automation. LV2 control ports change only once per block.

## Transport

`Transport` describes the host's playback state for the first sample of the block. A field the host did not send has its `has*` flag set to false:

| Fields | Flag |
|---|---|
| `sampleRate`, `playing`, `recording`, `looping` | always set |
| `tempo` (BPM) | `hasTempo` |
| `timeSigNumerator`, `timeSigDenominator` | `hasTimeSignature` |
| `samplePosition` | `hasSamplePosition` |
| `ppqPosition` (quarter notes from the song start) | `hasPpqPosition` |
| `barStartPpq` | `hasBarStart` |
| `loopStartPpq`, `loopEndPpq` | `hasLoop` |

## Smoothing

A jump in gain or cut-off between blocks clicks. The smoothers in `scalaplugin.dsp` ramp parameter values instead:

- `LinearSmoother(rampMs)` reaches the target in a fixed time;
- `ExpSmoother(timeMs)` approaches it like a one-pole filter.

Call `prepare(sampleRate)` and `reset(value)` from `prepare`, call `setTarget` once per block, and call `next()` once per sample. `Db.toGain` and `Db.fromGain` convert decibels.

## Latency and tail

- **Latency.** Override `latencySamples` for a plugin with lookahead. When the latency changes, call `host.latencyChanged()`; on LV2 it is reported through the `latency` output port.
- **Tail.** Override `tailSamples` with how long the output rings after the input stops, so hosts keep calling `process`. Use `Int.MaxValue` for a plugin that rings forever.
