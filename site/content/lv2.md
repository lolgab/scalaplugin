---
title: LV2
section: Reference
order: 3
description: How the LV2 wrapper maps scalaplugin to ports, atoms, options and state, and how its Turtle files are generated.
---
# LV2

## Ports

Ports are numbered in this order:

| Ports | Symbol | |
|---|---|---|
| audio inputs | `in_<bus>_<channel>` | every input bus, in order |
| audio outputs | `out_<bus>_<channel>` | |
| one control input per parameter | the parameter id | ranges, defaults, units, `lv2:integer`, `lv2:toggled`, `lv2:enumeration` with scale points, `pprops:logarithmic`; the bypass parameter is the `lv2:enabled` port, inverted |
| control output | `latency` | `lv2:reportsLatency` |
| atom input | `events_in` | only with `midiInput`: MIDI and `time:Position`, `lv2:connectionOptional` |

Optional audio buses are flagged `lv2:connectionOptional`. A port the host leaves unconnected reads as silence, and `inputConnected(bus)` reports false.

## Features

| Feature | Use |
|---|---|
| `urid:map` | optional; without it, as in `lv2apply`, a private URID table is used |
| `opts:options` with `bufsz:maxBlockLength` | the `maxBlockSize` passed to `prepare`; longer blocks are split |
| `state:interface` | state saved as one `atom:Chunk` property, `<plugin URI>#state` |
| `lv2:hardRTCapable` | declared: `run` never blocks or allocates in the wrapper |

## URIs

The plugin URI is `PluginInfo.lv2Uri` when it is set. Otherwise it is `<url>/<id>`, or `urn:scalaplugin:<id>` when the plugin has no `url`.

## Turtle

The metadata tool writes `manifest.ttl`, `plugins.ttl` and, for plugins with presets, `presets.ttl` from the same code, so the ports always match the binary:

```sh
metadata lv2 <bundle dir> binary=<library file name>
```

The bundler runs it for you.

## Not supported yet

- LV2 UI (`lv2ui_descriptor`). It comes with the scalaui integration ([GUI](gui.md)).
- MIDI output and `worker:schedule` for background work.
