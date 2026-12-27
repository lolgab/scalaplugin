package scalaplugin.vst3

import java.util.concurrent.atomic.AtomicInteger
import scala.scalanative.unsafe.*
import scala.scalanative.meta.LinktimeInfo
import scala.util.control.NonFatal
import scalaplugin.*
import scalaplugin.native.{Handles, Mem}
import Vst3Abi.*

/** The editor's `IPlugView` (offset 0) and `IPlugViewContentScaleSupport` (offset 8); the handle is at 16.
  *
  * Sizes: VST3 passes logical points on macOS and physical pixels elsewhere, so on Windows and Linux the editor's
  * logical size is multiplied by the content scale factor.
  */
final class Vst3View(owner: Vst3Instance, editor: Editor):
  import Vst3View.*

  private val refs = AtomicInteger(0)
  val native: Ptr[Byte] = Mem.calloc(24)
  private val handle = views.add(this)
  Mem.setPtr(native, 0, ViewTables.view)
  Mem.setPtr(native, 8, ViewTables.scale)
  Mem.setPtr(native, 16, handle)

  private var frame: Ptr[Byte] = null // IPlugFrame
  private var runLoop: Ptr[Byte] = null // IRunLoop (Linux)
  private var loopHandlers: List[LoopHandler] = Nil
  private var scale = 1.0
  private var width = editor.width
  private var height = editor.height
  private var isOpen = false

  private val physicalPixels = !LinktimeInfo.isMac
  private def toHost(v: Int): Int = if physicalPixels then math.round(v * scale).toInt else v
  private def fromHost(v: Int): Int = if physicalPixels then math.round(v / scale).toInt else v

  def addRef(): Int = refs.incrementAndGet()
  def release(): Int =
    val n = refs.decrementAndGet()
    if n == 0 then
      if isOpen then removed()
      setFrame(null)
      if owner.view.contains(this) then owner.view = None
      views.remove(handle)
      Mem.free(native)
    n

  def queryInterface(iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]): Int =
    val off =
      if sameUid(iid, FUnknown) || sameUid(iid, IPlugView) then 0
      else if sameUid(iid, IPlugViewContentScaleSupport) then 8
      else -1
    if off < 0 then
      !obj = null
      kNoInterface
    else
      addRef()
      !obj = native + off
      kResultOk

  def isPlatformTypeSupported(tpe: CString): Int =
    if tpe == null then kResultFalse
    else
      val t = fromCString(tpe)
      val ok =
        if LinktimeInfo.isMac then t == "NSView"
        else if LinktimeInfo.isWindows then t == "HWND"
        else t == "X11EmbedWindowID"
      if ok then kResultTrue else kResultFalse

  def attached(parent: Ptr[Byte], tpe: CString): Int =
    if parent == null || isPlatformTypeSupported(tpe) != kResultTrue then kResultFalse
    else
      val p =
        if LinktimeInfo.isMac then ParentWindow.Cocoa(parent)
        else if LinktimeInfo.isWindows then ParentWindow.Win32(parent)
        else ParentWindow.X11(Handles.toLong(parent))
      editor.open(p, scale, if runLoop != null then Some(loop) else None)
      isOpen = true
      kResultOk

  def removed(): Int =
    if isOpen then
      isOpen = false
      editor.close()
      unregisterLoopHandlers()
    kResultOk

  def getSize(rect: Ptr[Byte]): Int =
    if rect == null then kInvalidArgument
    else
      writeRect(rect, toHost(width), toHost(height))
      kResultOk

  def onSize(rect: Ptr[Byte]): Int =
    if rect == null then kInvalidArgument
    else
      val (w, h) = editor.resize(fromHost(Mem.i32(rect, 8) - Mem.i32(rect, 0)), fromHost(Mem.i32(rect, 12) - Mem.i32(rect, 4)))
      width = w; height = h
      kResultOk

  def canResize: Int = if editor.resizable then kResultTrue else kResultFalse

  def checkSizeConstraint(rect: Ptr[Byte]): Int =
    if rect == null then kInvalidArgument
    else
      val (minW, minH) = editor.minSize
      val (maxW, maxH) = editor.maxSize
      val w = fromHost(Mem.i32(rect, 8) - Mem.i32(rect, 0)).max(minW).min(maxW)
      val h = fromHost(Mem.i32(rect, 12) - Mem.i32(rect, 4)).max(minH).min(maxH)
      Mem.setI32(rect, 8, Mem.i32(rect, 0) + toHost(w))
      Mem.setI32(rect, 12, Mem.i32(rect, 4) + toHost(h))
      kResultTrue

  def setFrame(f: Ptr[Byte]): Int =
    if f != frame then
      if runLoop != null then
        unregisterLoopHandlers()
        Vst3Abi.release(runLoop)
        runLoop = null
      if frame != null then Vst3Abi.release(frame)
      frame = f
      if f != null then
        Vst3Abi.addRef(f)
        if LinktimeInfo.isLinux || LinktimeInfo.isFreeBSD then runLoop = Vst3Abi.queryInterface(f, IRunLoop)
    kResultOk

  def setScale(f: Float): Int =
    scale = if f > 0 then f.toDouble else 1.0
    editor.setScale(scale)
    kResultOk

  /** From the plugin: asks the host to resize the view (IPlugFrame::resizeView). */
  def requestResize(w: Int, h: Int): Boolean =
    frame != null && {
      val rect = stackalloc[Byte](16)
      writeRect(rect, toHost(w), toHost(h))
      val fn = CFuncPtr.fromPtr[CFuncPtr3[Ptr[Byte], Ptr[Byte], Ptr[Byte], CInt]](method(frame, 3))
      val ok = fn(frame, native, rect) == kResultOk
      if ok then { width = w; height = h }
      ok
    }

  private def writeRect(rect: Ptr[Byte], w: Int, h: Int): Unit =
    Mem.setI32(rect, 0, 0); Mem.setI32(rect, 4, 0); Mem.setI32(rect, 8, w); Mem.setI32(rect, 12, h)

  // ---- Linux: IRunLoop ----

  private object loop extends EditorLoop:
    def registerFd(fd: Int, onReadable: () => Unit): Unit =
      val h = LoopHandler(() => onReadable(), timer = false)
      val fn = CFuncPtr.fromPtr[CFuncPtr3[Ptr[Byte], Ptr[Byte], CInt, CInt]](method(runLoop, 3))
      if fn(runLoop, h.native, fd) == kResultOk then loopHandlers ::= h else h.release()

    def registerTimer(intervalMs: Int, onTimer: () => Unit): Unit =
      val h = LoopHandler(() => onTimer(), timer = true)
      val fn = CFuncPtr.fromPtr[CFuncPtr3[Ptr[Byte], Ptr[Byte], Long, CInt]](method(runLoop, 5))
      if fn(runLoop, h.native, intervalMs.toLong) == kResultOk then loopHandlers ::= h else h.release()

  private def unregisterLoopHandlers(): Unit =
    if runLoop != null then
      for h <- loopHandlers do
        val fn = CFuncPtr.fromPtr[CFuncPtr2[Ptr[Byte], Ptr[Byte], CInt]](method(runLoop, if h.timer then 6 else 4))
        fn(runLoop, h.native)
        h.release()
    loopHandlers = Nil

object Vst3View:
  private[vst3] val views = Handles[Vst3View]()
  inline def at(t: Ptr[Byte], inline off: Int): Vst3View = views.get(Mem.ptr(t - off, 16))

  def guard(where: String)(body: => Int): Int =
    try body
    catch
      case NonFatal(e) =>
        System.err.println(s"scalaplugin VST3: exception in IPlugView.$where: $e")
        e.printStackTrace()
        kInternalError

/** An `IEventHandler` or `ITimerHandler` for the host's run loop: vtable at 0, handle at 8. */
private final class LoopHandler(val callback: () => Unit, val timer: Boolean):
  private val refs = AtomicInteger(1)
  val native: Ptr[Byte] = Mem.calloc(16)
  private val handle = LoopHandler.handlers.add(this)
  Mem.setPtr(native, 0, if timer then ViewTables.timerHandler else ViewTables.eventHandler)
  Mem.setPtr(native, 8, handle)

  def addRef(): Int = refs.incrementAndGet()
  def release(): Int =
    val n = refs.decrementAndGet()
    if n == 0 then
      LoopHandler.handlers.remove(handle)
      Mem.free(native)
    n

  def queryInterface(iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]): Int =
    if sameUid(iid, FUnknown) || sameUid(iid, if timer then ITimerHandler else IEventHandler) then
      addRef()
      !obj = native
      kResultOk
    else
      !obj = null
      kNoInterface

private object LoopHandler:
  val handlers = Handles[LoopHandler]()
  inline def at(t: Ptr[Byte]): LoopHandler = handlers.get(Mem.ptr(t, 8))

private object ViewTables:
  import Vst3View.{at, guard}

  private def table(fns: CFuncPtr*): Ptr[Byte] =
    val p = Mem.permanent(fns.size * 8)
    for (f, i) <- fns.zipWithIndex do Mem.setFn(p, i * 8, f)
    p

  lazy val view: Ptr[Byte] = table(
    CFuncPtr3.fromScalaFunction[Ptr[Byte], Ptr[Byte], Ptr[Ptr[Byte]], CInt]((t, iid, obj) => at(t, 0).queryInterface(iid, obj)),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => at(t, 0).addRef()),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => at(t, 0).release()),
    CFuncPtr2.fromScalaFunction[Ptr[Byte], CString, CInt]((t, tpe) => at(t, 0).isPlatformTypeSupported(tpe)),
    CFuncPtr3.fromScalaFunction[Ptr[Byte], Ptr[Byte], CString, CInt]((t, p, tpe) => guard("attached")(at(t, 0).attached(p, tpe))),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => guard("removed")(at(t, 0).removed())),
    CFuncPtr2.fromScalaFunction[Ptr[Byte], CFloat, CInt]((_, _) => kResultFalse), // onWheel
    CFuncPtr4.fromScalaFunction[Ptr[Byte], CShort, CShort, CShort, CInt]((_, _, _, _) => kResultFalse), // onKeyDown
    CFuncPtr4.fromScalaFunction[Ptr[Byte], CShort, CShort, CShort, CInt]((_, _, _, _) => kResultFalse), // onKeyUp
    CFuncPtr2.fromScalaFunction[Ptr[Byte], Ptr[Byte], CInt]((t, r) => at(t, 0).getSize(r)),
    CFuncPtr2.fromScalaFunction[Ptr[Byte], Ptr[Byte], CInt]((t, r) => guard("onSize")(at(t, 0).onSize(r))),
    CFuncPtr2.fromScalaFunction[Ptr[Byte], Byte, CInt]((_, _) => kResultOk), // onFocus
    CFuncPtr2.fromScalaFunction[Ptr[Byte], Ptr[Byte], CInt]((t, f) => guard("setFrame")(at(t, 0).setFrame(f))),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => at(t, 0).canResize),
    CFuncPtr2.fromScalaFunction[Ptr[Byte], Ptr[Byte], CInt]((t, r) => guard("checkSizeConstraint")(at(t, 0).checkSizeConstraint(r)))
  )

  lazy val scale: Ptr[Byte] = table(
    CFuncPtr3.fromScalaFunction[Ptr[Byte], Ptr[Byte], Ptr[Ptr[Byte]], CInt]((t, iid, obj) => at(t, 8).queryInterface(iid, obj)),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => at(t, 8).addRef()),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => at(t, 8).release()),
    CFuncPtr2.fromScalaFunction[Ptr[Byte], CFloat, CInt]((t, f) => guard("setContentScaleFactor")(at(t, 8).setScale(f)))
  )

  private def runCallback(t: Ptr[Byte]): Unit =
    val h = LoopHandler.at(t)
    if h != null then
      try h.callback()
      catch case NonFatal(e) => System.err.println(s"scalaplugin VST3: exception in run loop callback: $e")

  lazy val eventHandler: Ptr[Byte] = table(
    CFuncPtr3.fromScalaFunction[Ptr[Byte], Ptr[Byte], Ptr[Ptr[Byte]], CInt]((t, iid, obj) => LoopHandler.at(t).queryInterface(iid, obj)),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => LoopHandler.at(t).addRef()),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => LoopHandler.at(t).release()),
    CFuncPtr2.fromScalaFunction[Ptr[Byte], CInt, Unit]((t, _) => runCallback(t))
  )

  lazy val timerHandler: Ptr[Byte] = table(
    CFuncPtr3.fromScalaFunction[Ptr[Byte], Ptr[Byte], Ptr[Ptr[Byte]], CInt]((t, iid, obj) => LoopHandler.at(t).queryInterface(iid, obj)),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => LoopHandler.at(t).addRef()),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](t => LoopHandler.at(t).release()),
    CFuncPtr1.fromScalaFunction[Ptr[Byte], Unit](t => runCallback(t))
  )
