---
title: Roadmap
section: Project
order: 1
description: What scalaplugin still needs to match JUCE, in priority order.
---
# Roadmap

What JUCE offers that is still missing, roughly in priority order:

1. **GUI with scalaui:** an embedded view in scalaui (prompt written), then a `gui` module with `ScalauiEditor`
   and parameter widgets (knob, slider, toggle, combo) that call `beginEdit`/`performEdit`/`endEdit`, plus the
   LV2 UI (`lv2ui_descriptor`, `ui:parent`, `ui:idleInterface`, `ui:resize`) driving a UI-side plugin instance
   through port events.
2. **MIDI output** (`midiOutput`) in both formats: VST3 output event lists, an LV2 atom output port.
3. **CLAP and Audio Unit v2/v3** wrappers. AU needs Objective-C classes and an `.component` bundle.
4. **64-bit processing** (`kSample64`), **sample-accurate automation helpers** (sub-block splitting by
   `ParamChange` events), and **bus layout negotiation** (accept mono/stereo variants).
5. **More DSP:** oversampling, FFT, resampling, convolution, a limiter and a compressor, all allocation free; plus
   a SIMD story (Scala Native vector intrinsics or C kernels).
6. **Standalone app** target (run the plugin with an audio/MIDI device, using scalaui for the window): needs
   audio I/O bindings (CoreAudio, WASAPI, ALSA/PipeWire).
7. **Tooling:**
   - `scalino` integration of the bundler (`scalino package --format vst3,lv2`?);
   - code signing and notarization on macOS;
   - an installer story;
   - pluginval in CI, and the C test hosts on Windows.
8. **Windows:** check `DllMain` initialization under the loader lock.

## Done

- VST3 MIDI controllers, channel pressure and pitch bend through `IMidiMapping` and hidden parameters.
- A bypass parameter (VST3 `kIsBypass`, LV2 `lv2:enabled`) with `processBypassed`.
- Factory presets: VST3 program list (`IUnitInfo` and a program change parameter), LV2 `pset:Preset`s.
- `scalaplugin.dsp`: biquad and state variable filters, one-pole, delay line, ADSR, PolyBLEP oscillators.
- An idiomatic, allocation-free API: `for` over `Indices`, `Events` and arrays, `Channel`, `OptDouble`.
- CI: the VST3 validator on macOS, Linux and Windows (x86_64 and ARM64), lilv and the C test hosts on Linux and
  macOS.
