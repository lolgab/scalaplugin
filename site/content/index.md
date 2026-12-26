---
title: Home
nav: Home
section: Guide
order: 0
layout: home
description: scalaplugin builds VST3 and LV2 audio plugins written in Scala Native, for Windows, macOS and Linux on x86_64 and ARM64, from one machine.
---
<div class="home-body">

# scalaplugin

**Audio plugins in Scala. VST3 and LV2, six platforms, one build machine.**

scalaplugin is a framework for audio plugins written in Scala and compiled ahead of time with Scala Native. You write the plugin once against a small API: parameters, a `process` method, state, an editor. One binary serves both VST3 and LV2. [scalino](https://github.com/lolgab/scalino) cross-compiles it for Windows, macOS and Linux on x86_64 and ARM64, all from one machine. No C++ is involved: the VST3 COM objects and the LV2 descriptors are written in Scala.

```sh
tools/bundle/bundle examples/gain --name "Scala Gain" --targets all --out dist
```

That one command produces a VST3 bundle carrying binaries for all six targets, plus an LV2 bundle per target. On a Mac it takes about 20 seconds.

## A plugin

```scala
import scala.scalanative.unsafe.*
import scalaplugin.*
import scalaplugin.dsp.{Db, LinearSmoother}

final class Gain extends AudioPlugin:
  val gain = param(FloatParam("gain", "Gain", -60, 12, 0, unit = "dB"))
  private val smoother = LinearSmoother(rampMs = 20)

  override def prepare(sampleRate: Double, maxBlockSize: Int): Unit =
    smoother.prepare(sampleRate)
    smoother.reset(Db.toGain(gain.value))

  def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
    smoother.setTarget(Db.toGain(gain.value))
    var i = 0
    while i < buffer.frames do
      val g = smoother.next().toFloat
      buffer.out(0)(i) = buffer.in(0)(i) * g
      buffer.out(1)(i) = buffer.in(1)(i) * g
      i += 1

object Gain:
  val descriptor = PluginDescriptor(PluginInfo(id = "com.example.gain", name = "Gain", vendor = "Example"))(Gain())

object Plugins extends PluginLibrary(Gain.descriptor):
  @exported("scalaplugin_init") def init(): Unit = install()
  def main(args: Array[String]): Unit = cli(args)
```

[Getting started](getting-started.md) walks through it line by line.

## What works today

- **VST3:**
  - effects and instruments, as single-component plugins;
  - sample-accurate parameter changes, notes, transport, state, side chains, latency and the editor view;
  - Steinberg's validator passes all 47 tests on macOS, Linux arm64 and Linux x86_64.
- **LV2:**
  - audio and control ports, MIDI and `time:Position` atoms, `state:interface`, a latency port and any block size;
  - runs in lilv on macOS and Linux.
- **Builds:** macOS, Linux and Windows on x86_64 and ARM64, all from one machine. Windows binaries are built but have not been run yet ([platforms](platforms.md)).
- **GUIs** will use [scalaui](https://github.com/lolgab/scalaui). The VST3 side is ready; scalaui needs an embedded-view mode first ([GUI](gui.md)).

The [roadmap](roadmap.md) lists what is missing compared with JUCE.

</div>
