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
2. **MIDI CC, pitch bend and aftertouch in VST3:** `IMidiMapping` with hidden parameters per channel and
   controller, as JUCE does. MIDI output (`midiOutput`) in both formats.
3. **Bypass parameter** (VST3 `kIsBypass`, LV2 `lv2:enabled`), and **programs/presets** (VST3 `IUnitInfo`
   program lists, LV2 presets as Turtle).
4. **CLAP and Audio Unit v2/v3** wrappers. AU needs Objective-C classes and an `.component` bundle.
5. **64-bit processing** (`kSample64`), **sample-accurate automation helpers** (sub-block splitting by
   `ParamChange` events), and **bus layout negotiation** (accept mono/stereo variants).
6. **DSP library:** biquads/SVF filters, oversampling, FFT, delay lines, envelopes, oscillators with band
   limiting, resampling, convolution, all allocation free; plus a SIMD story (Scala Native vector intrinsics or
   C kernels).
7. **Standalone app** target (run the plugin with an audio/MIDI device, using scalaui for the window): needs
   audio I/O bindings (CoreAudio, WASAPI, ALSA/PipeWire).
8. **Tooling:**
   - `scalino` integration of the bundler (`scalino package --format vst3,lv2`?);
   - code signing and notarization on macOS;
   - an installer story;
   - CI that runs the VST3 validator and lilv on all three OSes, plus pluginval.
9. **Windows testing:** run the validator on x64 and ARM64 Windows (CI runners), and check `DllMain`
   initialization under the loader lock.
