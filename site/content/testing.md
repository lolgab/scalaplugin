---
title: Testing
section: Guide
order: 8
description: Unit tests, Steinberg's VST3 validator, lilv for LV2, the C test hosts, Linux checks in Docker and CI.
---
# Testing

## Unit tests

```sh
scalino test modules/core
scalino test modules/lv2
```

Plugins can test their DSP the same way. Instantiate the class, set parameters with `p.value = ...`, and call `prepare` and `process`. `PluginHost.None` is the host by default, so `host.performEdit` just sets the value.

## VST3: Steinberg's validator

The validator in the [VST3 SDK](https://github.com/steinbergmedia/vst3sdk) loads a bundle and runs 47 conformance tests: bus arrangements, processing at many block sizes, state round trips, parameter flushes, and others.

```sh
git clone --recursive https://github.com/steinbergmedia/vst3sdk
cmake -S vst3sdk -B build -DCMAKE_BUILD_TYPE=Release -DSMTG_ENABLE_VSTGUI_SUPPORT=OFF \
  -DSMTG_ENABLE_VST3_PLUGIN_EXAMPLES=OFF -DSMTG_ENABLE_VST3_HOSTING_EXAMPLES=ON
cmake --build build --config Release --target validator
build/bin/Release/validator "dist/Scala Gain.vst3"
```

The SDK's configure step needs a few extra settings:

- **macOS with only the command line tools:** add `-DXCODE_VERSION=16.0`.
- **Linux:** install `libx11-dev`, `pkg-config` and `libgtkmm-3.0-dev` first. The SDK's editorhost sample needs them, even though the validator does not.

## LV2: lilv

```sh
export LV2_PATH=dist/lv2/<triple>
lv2info https://github.com/lolgab/scalaplugin/io.github.scalaplugin.gain
lv2apply -i in.wav -o out.wav -c gain -6.0206 https://github.com/lolgab/scalaplugin/io.github.scalaplugin.gain
```

`lv2apply` gives no `urid:map`, so the wrapper uses a private URID table there.

## MIDI and threads: the C test hosts

`tests/hosts/lv2_midi_host.c` loads an LV2 binary directly. It then runs four instances on four threads of its own, so the Scala runtime has to adopt threads it did not create. Each instance gets a note on and a note off. The test fails if an instance stays silent while the note is held, or still sounds after the release.

```sh
cc tests/hosts/lv2_midi_host.c -o lv2_midi_host -ldl -lpthread -lm
./lv2_midi_host dist/lv2/<triple>/scala-synth.lv2/scala-synth.so 2 11 10   # outputs, events port, latency port
```

`tests/hosts/vst3_midi_host.c` covers what the VST3 validator does not:

- `IMidiMapping` names a hidden parameter for each MIDI controller, and the controller lists it;
- the program change parameter applies a preset (the synth's "Pluck" sets the cut-off to 2500 Hz);
- a pitch bend sent the way hosts send it, as a change of the mapped parameter, bends a held note by two semitones
  up and down (measured from the output's zero crossings).

```sh
cc tests/hosts/vst3_midi_host.c -o vst3_midi_host -ldl -lm
./vst3_midi_host "dist/Scala Synth.vst3/Contents/MacOS/ScalaSynth"    # or Contents/<arch>-linux/Scala Synth.so
```

## Linux from a Mac

Docker runs the Linux binaries: arm64 natively on Apple silicon, and amd64 under emulation.

```sh
docker run --rm --platform linux/amd64 -v "$PWD/dist":/dist debian:12 ...
```

## CI

`.github/workflows/ci.yml` runs on Linux x64 and ARM64, macOS and Windows x64 and ARM64. On each runner it:

- runs the unit tests;
- builds the examples for that machine;
- builds the validator from the SDK and validates both bundles;
- on Linux, runs lilv (including the bypass) as well;
- on Linux and macOS, runs both C test hosts.

A separate job builds every target from macOS and uploads the bundles.
