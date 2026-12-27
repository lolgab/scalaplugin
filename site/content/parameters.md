---
title: Parameters
section: Guide
order: 2
description: Float, int, bool and choice parameters, value mappings, ids, and how hosts and editors change them.
---
# Parameters

Parameters are fields of the plugin, registered with `param`:

```scala
final class Filter extends AudioPlugin:
  val cutoff = param(FloatParam("cutoff", "Cutoff", 20, 20000, 1000, unit = "Hz", mapping = Mapping.Logarithmic, decimals = 0))
  val resonance = param(FloatParam("res", "Resonance", 0, 1, 0.2))
  val mode = param(ChoiceParam("mode", "Mode", IndexedSeq("Low pass", "Band pass", "High pass")))
  val octave = param(IntParam("octave", "Octave", -2, 2, 0))
  val bypass = param(BoolParam.bypass())
```

## Kinds

| Class | Read with | Values |
|---|---|---|
| `FloatParam(id, name, min, max, default, unit, mapping, decimals, automatable)` | `value` (Double), `float` | continuous |
| `IntParam(id, name, minInt, maxInt, defaultInt, unit, automatable)` | `int` | whole numbers, stepped in hosts |
| `BoolParam(id, name, defaultBool, automatable)` | `bool` | on or off |
| `BoolParam.bypass(id = "bypass", name = "Bypass")` | `bool` | the host's bypass switch ([bypass](processing.md#bypass)) |
| `ChoiceParam(id, name, choices, defaultIndex, automatable)` | `selected` | an index into `choices` |

Every parameter has a *plain* value, the one in its own unit, which is what `value` returns. It also has a *normalized* 0..1 value, which is what hosts automate. `toNormalized` and `fromNormalized` convert between the two. `format` and `parse` turn values into the text hosts show and back.

## Mappings

`FloatParam` maps its range to 0..1 in one of three ways:

- `Mapping.Linear`: the default.
- `Mapping.Skewed(skew)`: `normalized = ((plain - min) / (max - min)) ^ (1 / skew)`. A skew below 1 gives more resolution near `min`.
- `Mapping.Logarithmic`: for frequencies and times. Needs `min > 0`.

## Ids

The id is permanent. It must be an ASCII C identifier, because:

- LV2 uses it as the port symbol;
- its 31-bit hash becomes the VST3 `ParamID`;
- saved state stores parameters by id.

If two ids collide in their hash, the plugin's constructor throws, so the collision shows up the first time the plugin is built. Renaming a parameter's *name* is safe. Renaming its *id* breaks old projects and automation.

## Presets

Factory presets set some of the parameters, by id. Parameters a preset does not name keep their value:

```scala
override def presets = IndexedSeq(
  Preset("Init"),
  Preset("Pluck", "wave" -> 1, "cutoff" -> 2500, "attack" -> 1, "sustain" -> 0),
  Preset("Pad", "wave" -> 3, "attack" -> 600, "release" -> 2000)
)
```

- **VST3** hosts list them as the program list of the root unit (`IUnitInfo`), and select one through a program change parameter.
- **LV2** hosts list them as `pset:Preset`s, written to `presets.ttl` by the metadata tool. A preset's URI is made from its name, so reordering presets keeps the ones hosts saved.

`applyPreset(index)` applies one from code, without allocating; `currentPreset` is the last one applied. A preset that names an unknown id throws when the format wrapper reads the presets, that is the first time a host creates the plugin. User presets are the hosts' business: they save the plugin's [state](state.md).

## Threads

Values are stored atomically, so any thread may read or set a parameter without locks, and reading allocates nothing. `format` and `parse` do allocate, so keep them off the audio thread.

- **Host.** Before `process` runs, the wrapper applies the host's changes for the block. Each parameter then holds the block's last value. The individual changes are also in `Events`, with their sample offsets ([processing](processing.md#sample-accurate-automation)).
- **Editor.** An editor must tell the host about the user's gestures, so the host can record automation:

```scala
host.beginEdit(cutoff)            // mouse down
host.performEdit(cutoff, 2400.0)  // each move: sets the value and informs the host
host.endEdit(cutoff)              // mouse up
host.setParam(bypass, 1.0)        // all three in one call
```
