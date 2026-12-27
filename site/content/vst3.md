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

One object implements `IComponent`, `IAudioProcessor`, `IEditController` and `IProcessContextRequirements`, plus `IMidiMapping` when the plugin takes MIDI and `IUnitInfo` when it has presets, the way the SDK's `SingleComponentEffect` does. Hosts see the processor and the controller as "united". Parameters are shared directly, so the controller and the processor never exchange messages.

## Bus arrangements

`setBusArrangements` accepts only the declared channel counts. Hosts that ask for mono on a stereo plugin are refused and fall back to the declared layout.

## Parameters the wrapper adds

The edit controller lists the plugin's parameters first, then these, with ids in a range plugin parameter ids cannot hash to (`Param.ReservedHashBase` and up):

| Parameters | When | Flags | Turned into |
|---|---|---|---|
| one per MIDI channel and controller: CC 0-127, channel pressure, pitch bend (2080) | `midiInput` | `kIsReadOnly`, `kIsHidden` | `ControlChange`, `ChannelPressure` and `PitchBend` events, at the change's sample |
| `Program` | the plugin has presets | `kIsProgramChange`, `kIsList` | `applyPreset`; on the controller side, `restartComponent(kParamValuesChanged)` so the host reads the new values |

`IMidiMapping::getMidiControllerAssignment` names the MIDI parameters, the way JUCE does it. `IUnitInfo` describes one root unit whose program list holds the presets.

The bypass parameter gets `kIsBypass`, and the framework calls `processBypassed` while it is on.

## Not supported yet

- Note expression, and MIDI or event output.
- 64-bit processing (`kSample64`); hosts convert.
- Program data (`IProgramListData`) and sub-units.

The validator reports the missing 64-bit support as a warning, not a failure.

## Files

| File | Contents |
|---|---|
| `Vst3.scala` | exported entry points, the static `IPluginFactory3`, the `moduleinfo.json` generator |
| `Vst3Abi.scala` | result codes, struct offsets, interface ids, calling host objects |
| `Vtables.scala` | the vtables, built from Scala functions |
| `Vst3Instance.scala` | the plugin object |
| `Vst3View.scala` | `IPlugView` |
