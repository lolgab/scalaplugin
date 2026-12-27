---
title: DSP
section: Guide
order: 4
description: The allocation-free building blocks in scalaplugin.dsp - filters, delay lines, envelopes, oscillators, smoothers and conversions.
---
# DSP

`scalaplugin.dsp` has the building blocks most plugins need. They allocate only in `prepare` (the delay line) or not at all, so they are safe in `process`. Each object holds the state of one channel or one voice: make one per channel.

```scala
import scalaplugin.dsp.*
```

## Filters

All filters take a `FilterType`: `LowPass`, `HighPass`, `BandPass`, `Notch`, `Peak`, `LowShelf`, `HighShelf` or `AllPass`.

- **`Biquad`** is a second-order filter with the coefficient formulas of the RBJ Audio EQ Cookbook, run in transposed direct form II. `magnitude(frequency, sampleRate)` gives its response, for drawing an EQ curve. Use it for static or slowly changing filters.
- **`Svf`** is Andrew Simper's trapezoidal state variable filter. Its response matches the biquad's, but it stays stable and clean when the cut-off moves every sample. Use it for synth filters and modulation.
- **`OnePole`** is a one-pole low-pass, for control signals and gentle tone controls.

```scala
private val filters = Array.fill(2)(Svf())

def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
  for f <- filters do f.set(FilterType.LowPass, sampleRate, cutoff.value, q = resonance.value)
  buffer.copyInputsToOutputs()
  for ch <- buffer.outChannels; i <- buffer.indices do
    buffer.out(ch)(i) = filters(ch).process(buffer.out(ch)(i))
```

`set` is cheap and does not allocate, so calling it once per block, or once per sample for an `Svf`, is fine.

## DelayLine

A circular buffer of past samples, for delays, choruses and lookahead:

```scala
override def prepare(sampleRate: Double, maxBlockSize: Int): Unit =
  delay.prepare(maxDelaySamples = (sampleRate * 2).toInt)

// per sample
val wet = delay.read(delaySamples)   // a Double reads between samples (linear interpolation)
delay.push(x + wet * feedback)
```

`read(0)` is the last sample pushed.

## Adsr

An attack-decay-sustain-release envelope, output 0..1, with a linear attack and exponential decay and release:

```scala
env.prepare(sampleRate)
env.set(attackMs = 5, decayMs = 200, sustain = 0.7, releaseMs = 300)
env.noteOn()         // from the current level: retriggering does not click
env.noteOff()
val level = env.next()
env.isActive         // false once the release has finished: the voice is free
```

## Oscillator

A band-limited oscillator with the `Waveform`s `Sine`, `Saw`, `Square` and `Triangle`. Saw and square use PolyBLEP, which removes most aliasing at little cost; the triangle integrates the band-limited square.

```scala
osc.waveform = Waveform.Saw
osc.setFrequency(Pitch.noteToHz(note), sampleRate)
val s = osc.next()
```

## Smoothers and conversions

- `LinearSmoother` and `ExpSmoother`, see [smoothing](processing.md#smoothing);
- `Db.toGain`, `Db.fromGain`;
- `Pitch.noteToHz`, `Pitch.hzToNote` (A4 = 440 Hz unless given).

## An example

`examples/synth` puts these together: 16 voices, each an `Oscillator` and an `Adsr`, through an `Svf`, with pitch bend, in about 100 lines and without allocating in `process`.
