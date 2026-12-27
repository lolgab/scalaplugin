---
title: GUI
section: Guide
order: 6
description: The Editor interface, how hosts embed plugin views on each OS, and the status of the scalaui integration.
---
# GUI

A plugin without an editor gets the host's generic one, built from its parameters. For a custom GUI, return an `Editor` from `createEditor`:

```scala
override def createEditor(): Option[Editor] = Some(MyEditor(this))
```

`createEditor` runs each time the user opens the editor window.

## The Editor interface

```scala
trait Editor:
  def width: Int                  // initial size, logical pixels
  def height: Int
  def resizable: Boolean = false
  def minSize: (Int, Int)
  def maxSize: (Int, Int)
  def open(parent: ParentWindow, scale: Double, loop: Option[EditorLoop]): Unit
  def idle(): Unit
  def resize(width: Int, height: Int): (Int, Int)
  def setScale(scale: Double): Unit
  def close(): Unit
```

The host owns the window and its event loop, and the editor only creates a child view inside it. All of these methods run on the host's UI thread.

| OS | `ParentWindow` | The editor creates |
|---|---|---|
| macOS | `Cocoa(nsView)` | a subview of the host's `NSView` |
| Windows | `Win32(hwnd)` | a `WS_CHILD` window |
| Linux | `X11(window)` | a child X11 window on its own connection |

- **Events on Linux.** The host drives Linux editors. VST3 hosts pass an `EditorLoop`, which watches the X11 connection's file descriptor and runs a timer. Hosts that do not pass one call `idle()` regularly instead.
- **Sizes.** Sizes are logical pixels. The wrapper converts them to the physical pixels Windows and Linux hosts expect, using the scale factor the host reports.
- **Resizing.** To resize from inside the editor, call `host.requestEditorResize(w, h)`.

## Changing parameters

Editors change parameters through the host, so automation gets recorded ([parameters](parameters.md#threads)). To show values, read the parameters directly: they are atomic, and the editor sees the host's automation too.

## scalaui

GUIs are meant to use [scalaui](https://github.com/lolgab/scalaui), the immediate-mode toolkit for Scala Native. The VST3 side is done: `IPlugView`, content scaling, resizing and the Linux run loop.

Today scalaui owns its window and its event loop, and a plugin can do neither. The planned `gui` module (`ScalauiEditor`, plus knob, slider, toggle and menu widgets bound to parameters) and the LV2 UI wait for an embedded-view mode in scalaui, specified in [`prompts/scalaui-embedded-view.md`](https://github.com/lolgab/scalaplugin/blob/master/prompts/scalaui-embedded-view.md).
