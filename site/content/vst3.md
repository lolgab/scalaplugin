---
title: VST3
section: Reference
order: 2
description: How the VST3 wrapper maps scalaplugin to the VST3 interfaces, what is supported and what is not yet.
---
# VST3

The wrapper implements the VST3 COM interfaces in Scala, with no SDK code linked. Struct layouts and interface ids were checked against the SDK 3.8.1 headers; the SDK is MIT licensed since 3.8.

## Mapping

| scalaplugin | VST3 |
|---|---|
| `PluginInfo.id` | class id: MD5 of `scalaplugin:vst3:<id>`, unless `vst3ClassId` is given |
| `Category`, `Subcategory` | class subcategories such as `Fx\|Dynamics` or `Instrument\|Synth` |
| `FloatParam`, `IntParam`, `BoolParam`, `ChoiceParam` | parameters with step counts, units and value strings; `ParamID` is the id's 31-bit hash |
| `BusLayout` | audio buses; optional buses start inactive |
| `midiInput` | one event input bus |
| `process` | `IAudioProcessor::process`, with parameter queues turned into `ParamChange` events and the `ProcessContext` into `Transport` |
| state | `IComponent::getState`/`setState`; the controller state is empty |
| `Editor` | `IPlugView`, `IPlugViewContentScaleSupport`, and `IRunLoop` on Linux |
| `latencySamples`, `tailSamples` | `getLatencySamples`, `getTailSamples` |

## Single component

One object implements `IComponent`, `IAudioProcessor`, `IEditController` and `IProcessContextRequirements`, the way the SDK's `SingleComponentEffect` does. Hosts see the processor and the controller as "united". Parameters are shared directly, so the controller and the processor never exchange messages.

## Bus arrangements

`setBusArrangements` accepts only the declared channel counts. Hosts that ask for mono on a stereo plugin are refused and fall back to the declared layout.

## Not supported yet

- MIDI controllers, pitch bend and channel pressure. They need `IMidiMapping` and hidden parameters.
- Note expression, and MIDI or event output.
- 64-bit processing (`kSample64`); hosts convert.
- A bypass parameter (`kIsBypass`), program lists, and units (`IUnitInfo`).

The validator reports the missing bypass, MIDI mapping and 64-bit support as warnings, not failures.

## Files

| File | Contents |
|---|---|
| `Vst3.scala` | exported entry points, the static `IPluginFactory3`, the `moduleinfo.json` generator |
| `Vst3Abi.scala` | result codes, struct offsets, interface ids, calling host objects |
| `Vtables.scala` | the vtables, built from Scala functions |
| `Vst3Instance.scala` | the plugin object |
| `Vst3View.scala` | `IPlugView` |
