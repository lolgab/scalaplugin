# scalaui: embedded child views for audio plugin GUIs

Context: I'm building an audio plugin framework (VST3, LV2) in Scala Native in
`../audio-plugins`. Plugin GUIs must use scalaui. A plugin is a shared library
(`.dylib`/`.so`/`.dll`, built by scalino with `--native-target dynamic`) loaded
into a host DAW. Several instances, and several different plugins built with
scalaui, can live in the same process, and the library may be unloaded.

The host gives the plugin a **parent handle** and expects a **child view** in it:

| OS | parent | plugin must | driven by |
|---|---|---|---|
| macOS | `NSView*` | `addSubview:` its own NSView | host's main run loop is running; plugin may add an `NSTimer`/`CVDisplayLink` |
| Windows | `HWND` | create a `WS_CHILD` window with that parent | host pumps messages; plugin's WndProc gets them; plugin may `SetTimer` |
| Linux | X11 `Window` id (no Wayland in VST3/LV2) | open its own X11 connection, create a child of that window (XEmbed-style) | VST3 `IRunLoop` (register the X11 fd + a timer) or LV2 idle interface (`idle()` called periodically on the UI thread) |

The plugin must never own the event loop: no `[NSApp run]`, no
`nextEventMatchingMask:` on NSApp, no `PeekMessage(NULL, ...)`, no blocking
`App.run`. All calls happen on the host's UI thread.

## What exists today (from reading the code)

- `App.run` (modules/ui/.../App.scala:14) owns the loop; `paint()` (:54-84) is
  the frame and could become a reusable runner. `Context`, `ctx.input.handle`,
  `DamageTracker` and `TrackedBackend` are already public.
- macOS (CocoaWindow.scala:355-377, scalaui_objc.c): sets up NSApp
  (activation policy, `finishLaunching`, `activateIgnoringOtherApps`, kAEGetURL
  handler), creates an NSWindow, registers Obj-C classes under fixed names
  `ScaluiView`/`ScaluiAccessElement`, and reads input from NSApp's event queue
  filtered by window: the view itself has no mouse/key methods, so inside a
  host it would get no input. Globals: `sv_resize_cb`, `liveResize`, `appStarted`.
- Windows (Win32Window.scala:555-589): `SetProcessDPIAware()`,
  `RegisterClassExW("ScalauiWindow")` with `GetModuleHandleW(NULL)` (the exe,
  not the DLL), top-level `WS_OVERLAPPEDWINDOW`; `pollEvents` does
  `PeekMessageW(msg, NULL, ...)`, which pumps the host's messages.
- Linux X11 (X11Window.scala): own socket per window (good), but
  `parent = c.rootWindow` is hardcoded, WM protocol setup is always done, the fd
  is private, `Window.create` prefers Wayland if `WAYLAND_DISPLAY` is set, and
  `PlatformClipboard.backend` is a global overwritten per window.
- GPU: Metal attaches a CAMetalLayer to `nativeHandle` (works on any NSView
  we own; `close()` leaks device/queue/layer), D3D11/12 swapchain from the
  HWND (works for a child), Vulkan and the CPU renderer go through
  `Window.present`.

## Requested

1. **Host-driven runner.** Split `App.run` into a `UiSession(window, backend, style)(frame)`
   with `handle(Event)`, `tick(): Boolean` (poll this window's events, paint
   if dirty) and `close()`. `App.run` becomes a loop over it, unchanged in
   behavior.
2. **`Window.createChild(parent: ParentHandle, w, h, scale)`** in each backend,
   returning the same `Window` trait so `GpuBackend.create` works unchanged:
   - macOS: no NSApp setup at all. A per-view NSView subclass added with
     `addSubview:`; implement `mouseDown/Up/Dragged/Moved`, `rightMouse*`,
     `otherMouse*`, `scrollWheel:`, `keyDown/Up` (text via
     `interpretKeyEvents`/`NSTextInputClient`), `flagsChanged:`, tracking area,
     `acceptsFirstResponder`, `acceptsFirstMouse:`, `viewDidChangeBackingProperties`,
     pushing events into the view's own queue. Per-view state instead of
     globals. Obj-C class names unique per loaded image (e.g. suffix from the
     image's address or a random id), disposed on unload if possible.
   - Windows: `WS_CHILD|WS_VISIBLE|WS_CLIPCHILDREN|WS_CLIPSIBLINGS`, parent = host
     HWND, class registered with the DLL's `HINSTANCE`
     (`GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS)`) under a
     per-module unique name, unregistered when the last view closes. No
     `SetProcessDPIAware`: per-monitor DPI from the window
     (`GetDpiForWindow`), and the scale the host passes. Keyboard focus
     on click (`SetFocus`), `WM_GETDLGCODE` returning `DLGC_WANTALLKEYS`.
     `pollEvents` must only process messages already delivered to this
     window's WndProc, never `PeekMessage(NULL, ...)`.
   - Linux: X11 child of the given window id: no WM_PROTOCOLS, title or
     `_NET_WM_*`; set `_XEMBED_INFO`; follow `ConfigureNotify`; always X11
     even when `WAYLAND_DISPLAY` is set (hosts run under XWayland). Expose the
     connection fd. Clipboard backend per window, not global.
3. **`EmbeddedView`** in `ui`, built on 1 and 2:

   ```scala
   enum ParentHandle:
     case NSView(view: Ptr[Byte])
     case Hwnd(hwnd: Ptr[Byte])
     case X11(window: Long)

   trait EmbeddedView:
     def idle(): Unit                     // poll this view's events, paint if dirty; never blocks
     def fd: Option[Int]                  // X11 socket, for VST3 IRunLoop.registerEventHandler
     def resize(w: Int, h: Int): Unit     // logical pixels
     def size: (Int, Int)
     def setScale(scale: Double): Unit    // VST3 IPlugViewContentScaleSupport, LV2 ui:scaleFactor
     def requestRepaint(): Unit           // e.g. a parameter changed from automation
     def onResizeRequest(f: (Int, Int) => Boolean): Unit // view wants a new size; host may refuse
     def close(): Unit                    // destroy child window, GPU backend, timers

   object EmbeddedView:
     def open(parent: ParentHandle, width: Int, height: Int, scale: Double = 1.0,
              style: Style = Style.Dark, autoTimer: Boolean = true)(frame: Ui => Unit): EmbeddedView
   ```

   `autoTimer = true` installs an NSTimer (macOS) or `SetTimer` (Windows) at
   ~60 Hz calling `idle()`; on Linux the host calls `idle()` (LV2) or the fd/
   timer callbacks (VST3). With `autoTimer = false` the caller drives
   everything.
4. **No process-wide side effects in embedded mode:** no NSApp activation,
   menus, tray, URL handlers, notifications, `SetProcessDPIAware`, signal
   handlers. Accessibility optional and off by default in embedded mode
   (AT-SPI thread joined on close if it was started). `MetalBackend.close`
   releases its objects. Open/close an embedded view 100 times without
   leaking (test).
5. **Several views at once** from the same library, and from two different
   libraries in one process (test with two copies of a test dylib).
6. **Example + test harness:** `examples/embedded-host`: a tiny app that
   creates a native top-level window per platform, loads a test plugin-like
   dylib built with `--native-target dynamic`, passes its content view / HWND
   / X11 window as parent, drives it like a DAW would (NSTimer, message loop,
   or an idle timer on Linux), resizes it, closes and reopens it.

Keep `App.run` and every existing example working. Document embedding in the
docs site ("Embedding in a host window").

Note: scalino currently needs workarounds to build shared libraries (no
`ScalaNativeInit` with a main class, empty `.so` on Linux, exports too many
symbols). See `../audio-plugins/prompts/scalino-shared-libraries.md`; the
`../audio-plugins` repo has a C shim that works around them until scalino is fixed.
