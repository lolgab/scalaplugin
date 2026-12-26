---
title: Getting started
section: Guide
order: 1
description: Install scalino, write a first plugin, build it as VST3 and LV2 and load it in a DAW.
---
# Getting started

## Requirements

- [scalino](https://github.com/lolgab/scalino) 0.0.41 or newer. It brings Scala 3, Scala Native and the cross-compilation sysroots; no JVM is needed.
- On macOS, the Xcode command line tools (`codesign`, `lipo`).
- A clone of this repository. Plugins depend on its modules by path until releases are published.

```sh
git clone https://github.com/lolgab/scalaplugin
cd scalaplugin
scalino package tools/bundle -o tools/bundle/bundle    # the bundler, once
```

## A project

A plugin project is a directory with Scala sources and a `project.scala`:

```scala
//> using dependsOn ../scalaplugin/modules/plugin
```

`modules/plugin` pulls in the core API and both format wrappers. Then write the plugin:

```scala
import scala.scalanative.unsafe.*
import scalaplugin.*
import scalaplugin.dsp.{Db, LinearSmoother}

final class Gain extends AudioPlugin:
  val gain = param(FloatParam("gain", "Gain", -60, 12, 0, unit = "dB", decimals = 1))
  private val smoother = LinearSmoother(rampMs = 20)

  override def prepare(sampleRate: Double, maxBlockSize: Int): Unit =
    smoother.prepare(sampleRate)
    smoother.reset(Db.toGain(gain.value))

  def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
    smoother.setTarget(Db.toGain(gain.value))
    val channels = math.min(buffer.mainInputChannels, buffer.mainOutputChannels)
    var i = 0
    while i < buffer.frames do
      val g = smoother.next().toFloat
      var ch = 0
      while ch < channels do
        buffer.out(ch)(i) = buffer.in(ch)(i) * g
        ch += 1
      i += 1
```

- `param(...)` registers a parameter. Declaration order is the order hosts show ([parameters](parameters.md)).
- `prepare` runs before processing starts. Allocate there, never in `process` ([processing](processing.md)).
- `process` reads parameters directly. The framework has already applied the host's changes for the block.

## Describe and register it

```scala
object Gain:
  val descriptor: PluginDescriptor = PluginDescriptor(
    PluginInfo(
      id = "com.example.gain",
      name = "Example Gain",
      vendor = "Example",
      version = "1.0.0",
      url = "https://example.com",
      subcategory = Subcategory.Utility
    )
  )(Gain())

object Plugins extends PluginLibrary(Gain.descriptor):
  @exported("scalaplugin_init") def init(): Unit = install()
  def main(args: Array[String]): Unit = cli(args)
```

- `PluginInfo.id` is permanent. The VST3 class id and the LV2 URI are derived from it, and hosts store them in projects.
- `PluginLibrary` takes every plugin of the library. One binary can hold several plugins.
- `scalaplugin_init` is how the library finds your plugins when a host loads it. The name is fixed.
- `main` turns the same sources into the metadata tool, which writes the LV2 Turtle files and the VST3 `moduleinfo.json`.

## Build

```sh
tools/bundle/bundle path/to/project --name "Example Gain" --out dist           # this machine
tools/bundle/bundle path/to/project --name "Example Gain" --targets all --out dist
```

[Building and bundling](building.md) covers targets, the output layout and where to install the bundles.

## Load it

Copy `dist/Example Gain.vst3` into the VST3 folder and the LV2 bundle into the LV2 folder, then rescan plugins in the DAW:

| | VST3 | LV2 |
|---|---|---|
| macOS | `~/Library/Audio/Plug-Ins/VST3` | `~/Library/Audio/Plug-Ins/LV2` |
| Linux | `~/.vst3` | `~/.lv2` |
| Windows | `C:\Program Files\Common Files\VST3` | `%APPDATA%\LV2` |

The repository has two complete examples:

- `examples/gain`: an effect with smoothing and a phase switch;
- `examples/synth`: a 16-voice synthesizer with note handling and envelopes.
