package scalaplugin

import scala.scalanative.unsafe.Ptr

/** The native window a host gives an editor to live in. */
enum ParentWindow:
  /** macOS: an `NSView*`; the editor adds its own subview. */
  case Cocoa(nsView: Ptr[Byte])

  /** Windows: an `HWND`; the editor creates a `WS_CHILD` window in it. */
  case Win32(hwnd: Ptr[Byte])

  /** Linux: an X11 window id; the editor opens its own X11 connection and creates a child window. */
  case X11(window: Long)

/** How the host drives a Linux editor's event loop: VST3 hosts poll the X11 descriptor and fire a timer through
  * `IRunLoop`, LV2 hosts call `idle()`. On macOS and Windows the editor runs from the host's own run loop.
  */
trait EditorLoop:
  /** Called when `fd` becomes readable. */
  def registerFd(fd: Int, onReadable: () => Unit): Unit
  def registerTimer(intervalMs: Int, onTimer: () => Unit): Unit

/** A plugin GUI. All methods run on the host's UI thread. Implement it with scalaui via the `gui` module, or directly. */
trait Editor:
  /** Initial size in logical pixels. */
  def width: Int
  def height: Int

  def resizable: Boolean = false
  def minSize: (Int, Int) = (width, height)
  def maxSize: (Int, Int) = (width, height)

  /** Creates the editor's view inside `parent`. `loop` is given on Linux when the host can drive the editor (VST3
    * `IRunLoop`); when it is None the host calls [[idle]] periodically instead.
    */
  def open(parent: ParentWindow, scale: Double, loop: Option[EditorLoop]): Unit

  /** Polls events and repaints if needed. Never blocks. */
  def idle(): Unit

  /** The host resized the view. Returns the size actually used. */
  def resize(width: Int, height: Int): (Int, Int) = (this.width, this.height)

  def setScale(scale: Double): Unit = ()

  /** Destroys the view. The editor object is not reused after this. */
  def close(): Unit
