---
title: State
section: Guide
order: 5
description: How plugin state is saved in projects and presets, and how to add and version your own data.
---
# State

Hosts save a plugin's state in projects and presets. Parameters are saved for you, and there is nothing to write for them. VST3 and LV2 use the same format, so a state blob is portable between the formats.

## Extra state

Data that is not a parameter (a loaded sample's path, a step sequence, an editor's zoom) goes in the extra state:

```scala
final class Sequencer extends AudioPlugin:
  private val steps = new Array[Boolean](16)

  override def stateVersion: Int = 2

  override def saveExtraState(out: java.io.DataOutputStream): Unit =
    steps.foreach(out.writeBoolean)

  override def loadExtraState(in: java.io.DataInputStream, version: Int): Unit =
    val n = if version >= 2 then 16 else 8
    for i <- 0 until n do steps(i) = in.readBoolean()
```

`version` is the value `stateVersion` had when the state was saved. Raise `stateVersion` whenever the layout changes, and keep reading the old versions.

## Format

The blob is the magic `SPST`, a format version, your `stateVersion`, then each parameter as its id and plain value, then the extra bytes. Because parameters are stored by id:

- adding a parameter keeps old states loading, and the new parameter keeps its current value (the default, in a fresh instance);
- removing a parameter makes old states skip its value;
- reordering parameters changes nothing.

Loading happens on the main thread. Parameters are atomic, so a load is safe while audio runs. Extra state you share with `process` needs your own synchronization; a lock-free swap of a preallocated object is the usual way.
