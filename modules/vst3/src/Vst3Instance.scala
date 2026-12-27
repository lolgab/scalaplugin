package scalaplugin.vst3

import java.util.concurrent.atomic.AtomicInteger
import scala.scalanative.unsafe.*
import scala.util.control.NonFatal
import scalaplugin.*
import scalaplugin.native.{Handles, Mem}
import Vst3Abi.*

/** One VST3 plugin instance: a single COM object that is component, audio processor and edit controller at once (like
  * the SDK's `SingleComponentEffect`). Its native part is
  *
  * {{{
  * 0  IComponent*                   (with IPluginBase)
  * 8  IAudioProcessor*
  * 16 IEditController*              (with IPluginBase)
  * 24 IProcessContextRequirements*
  * 32 handle of this Scala object
  * 40 IMidiMapping*                 (plugins that take MIDI)
  * 48 IUnitInfo*                    (plugins with presets: the program list)
  * }}}
  */
final class Vst3Instance(val descriptor: PluginDescriptor):
  import Vst3Instance.*

  val plugin: AudioPlugin = descriptor.create()
  private val info = descriptor.info
  private val params = plugin.params
  private val refs = AtomicInteger(0)

  private val presets = plugin.presets
  plugin.preparePresets()

  /** What the edit controller lists: the plugin's parameters, then the program change, then the MIDI controllers. */
  val controllerParams: IndexedSeq[ControllerParam] =
    params.map(PluginParam(_)) ++
      Option.when(presets.nonEmpty)(ProgramParam(plugin)) ++
      (if info.midiInput then (0 until MidiControllers.Count).map(MidiControllerParam(_)) else Nil)

  // ParamID -> parameter, by binary search over sorted ids (allocation free on the audio thread)
  private val (sortedIds, sortedParams) =
    val sorted = controllerParams.sortBy(_.id)
    (sorted.map(_.id).toArray, sorted.toArray)

  /** The parameter with VST3 id `id`, or -1, as an index into the sorted ids. */
  private def find(id: Int): Int =
    val i = java.util.Arrays.binarySearch(sortedIds, id)
    if i < 0 then -1 else i

  def paramById(id: Int): Option[ControllerParam] =
    val i = find(id)
    Option.when(i >= 0)(sortedParams(i))

  private val buffer = AudioBuffer(info.buses)
  private val events = Events()
  private val transport = Transport()
  private val eventBuf = Mem.calloc(EventStruct.Size)
  private var sampleRate = 44100.0
  private var maxBlock = 1024
  private var initialized = false
  @volatile private var handler: Ptr[Byte] = null // IComponentHandler
  private[vst3] var hostContext: Ptr[Byte] = null
  @volatile private[vst3] var view: Option[Vst3View] = None

  val native: Ptr[Byte] = Mem.calloc(56)
  private val handle = instances.add(this)
  Mem.setPtr(native, 0, Vtables.component)
  Mem.setPtr(native, 8, Vtables.processor)
  Mem.setPtr(native, 16, Vtables.controller)
  Mem.setPtr(native, 24, Vtables.contextRequirements)
  Mem.setPtr(native, 32, handle)
  Mem.setPtr(native, 40, Vtables.midiMapping)
  Mem.setPtr(native, 48, Vtables.unitInfo)

  plugin.host = Vst3Host(this)


  // ---- FUnknown ----

  def queryInterface(iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]): Int =
    val off =
      if sameUid(iid, FUnknown) || sameUid(iid, IComponent) || sameUid(iid, IPluginBase) then 0
      else if sameUid(iid, IAudioProcessor) then 8
      else if sameUid(iid, IEditController) then 16
      else if sameUid(iid, IProcessContextRequirements) then 24
      else if sameUid(iid, IMidiMapping) && info.midiInput then 40
      else if sameUid(iid, IUnitInfo) && presets.nonEmpty then 48
      else -1
    if off < 0 then
      !obj = null
      kNoInterface
    else
      addRef()
      !obj = native + off
      kResultOk

  def addRef(): Int = refs.incrementAndGet()

  def release(): Int =
    val n = refs.decrementAndGet()
    if n == 0 then destroy()
    n

  private def destroy(): Unit =
    setHandler(null)
    if hostContext != null then { Vst3Abi.release(hostContext); hostContext = null }
    instances.remove(handle)
    Mem.free(native)
    Mem.free(eventBuf)

  // ---- IPluginBase (shared by component and controller: initialized once) ----

  def initialize(context: Ptr[Byte]): Int =
    if !initialized then
      initialized = true
      if context != null then
        Vst3Abi.addRef(context)
        hostContext = context
    kResultOk

  def terminate(): Int =
    if initialized then
      initialized = false
      if hostContext != null then { Vst3Abi.release(hostContext); hostContext = null }
    kResultOk

  // ---- IComponent ----

  private def audioBuses(dir: Int): Seq[Bus] = if dir == kInput then info.buses.inputs else info.buses.outputs
  private def hasEventBus(dir: Int): Boolean = if dir == kInput then info.midiInput else info.midiOutput

  def getBusCount(mediaType: Int, dir: Int): Int =
    if mediaType == kAudio then audioBuses(dir).size
    else if mediaType == kEvent then (if hasEventBus(dir) then 1 else 0)
    else 0

  def getBusInfo(mediaType: Int, dir: Int, index: Int, out: Ptr[Byte]): Int =
    if index < 0 || index >= getBusCount(mediaType, dir) then kInvalidArgument
    else
      Mem.setI32(out, BusInfo.mediaType, mediaType)
      Mem.setI32(out, BusInfo.direction, dir)
      if mediaType == kAudio then
        val bus = audioBuses(dir)(index)
        Mem.setI32(out, BusInfo.channelCount, bus.channels)
        Mem.writeUtf16(bus.name, out + BusInfo.name, 128)
        Mem.setI32(out, BusInfo.busType, if index == 0 then kMain else kAux)
        Mem.setI32(out, BusInfo.flags, if bus.optional then 0 else kDefaultActive)
      else
        Mem.setI32(out, BusInfo.channelCount, 16)
        Mem.writeUtf16(if dir == kInput then "MIDI In" else "MIDI Out", out + BusInfo.name, 128)
        Mem.setI32(out, BusInfo.busType, kMain)
        Mem.setI32(out, BusInfo.flags, kDefaultActive)
      kResultTrue

  def activateBus(mediaType: Int, dir: Int, index: Int, state: Boolean): Int =
    if index < 0 || index >= getBusCount(mediaType, dir) then kInvalidArgument
    else
      if mediaType == kAudio && dir == kInput then buffer.setInputConnected(index, state)
      kResultTrue

  def setActive(state: Boolean): Int =
    if state then
      plugin.prepare(sampleRate, maxBlock)
      plugin.reset()
    else plugin.releaseResources()
    kResultOk

  def setState(stream: Ptr[Byte]): Int =
    if stream == null then kInvalidArgument
    else if State.load(plugin, Streams.readAll(stream)) then kResultOk
    else kResultFalse

  def getState(stream: Ptr[Byte]): Int =
    if stream == null then kInvalidArgument
    else if Streams.writeAll(stream, State.save(plugin)) then kResultOk
    else kResultFalse

  // ---- IAudioProcessor ----

  def setBusArrangements(ins: Ptr[Long], numIns: Int, outs: Ptr[Long], numOuts: Int): Int =
    if numIns < 0 || numOuts < 0 then kInvalidArgument
    else
      val inOk = numIns == info.buses.inputs.size &&
        info.buses.inputs.indices.forall(i => java.lang.Long.bitCount(ins(i)) == info.buses.inputs(i).channels)
      val outOk = numOuts == info.buses.outputs.size &&
        info.buses.outputs.indices.forall(i => java.lang.Long.bitCount(outs(i)) == info.buses.outputs(i).channels)
      if inOk && outOk then kResultTrue else kResultFalse

  def getBusArrangement(dir: Int, index: Int, arr: Ptr[Long]): Int =
    val buses = audioBuses(dir)
    if index < 0 || index >= buses.size then kInvalidArgument
    else
      !arr = arrangement(buses(index).channels)
      kResultTrue

  def setupProcessing(setup: Ptr[Byte]): Int =
    if Mem.i32(setup, ProcessSetup.symbolicSampleSize) != kSample32 then kResultFalse
    else
      maxBlock = math.max(1, Mem.i32(setup, ProcessSetup.maxSamplesPerBlock))
      sampleRate = Mem.f64(setup, ProcessSetup.sampleRate)
      transport.sampleRate = sampleRate
      kResultOk

  def latency: Int = plugin.latencySamples

  def tail: Int =
    val t = plugin.tailSamples
    if t == Int.MaxValue then -1 /* kInfiniteTail */ else t

  def process(data: Ptr[Byte]): Int =
    if Mem.i32(data, ProcessData.symbolicSampleSize) != kSample32 then kInvalidArgument
    else
      events.clear()
      readParamChanges(Mem.ptr(data, ProcessData.inputParameterChanges))
      val frames = Mem.i32(data, ProcessData.numSamples)
      if frames > 0 then
        readEvents(Mem.ptr(data, ProcessData.inputEvents))
        readContext(Mem.ptr(data, ProcessData.processContext))
        connect(data, frames)
        if plugin.bypassed then plugin.processBypassed(buffer, events, transport)
        else plugin.process(buffer, events, transport)
      kResultOk

  private def readParamChanges(changes: Ptr[Byte]): Unit =
    if changes != null then
      val count = CFuncPtr.fromPtr[CFuncPtr1[Ptr[Byte], CInt]](method(changes, 3)).apply(changes)
      val getData = CFuncPtr.fromPtr[CFuncPtr2[Ptr[Byte], CInt, Ptr[Byte]]](method(changes, 4))
      val offset = stackalloc[CInt]()
      val value = stackalloc[CDouble]()
      var q = 0
      while q < count do
        val queue = getData(changes, q)
        if queue != null then
          val id = CFuncPtr.fromPtr[CFuncPtr1[Ptr[Byte], CInt]](method(queue, 3)).apply(queue)
          val points = CFuncPtr.fromPtr[CFuncPtr1[Ptr[Byte], CInt]](method(queue, 4)).apply(queue)
          val getPoint = CFuncPtr.fromPtr[CFuncPtr4[Ptr[Byte], CInt, Ptr[CInt], Ptr[CDouble], CInt]](method(queue, 5))
          val found = find(id)
          if found >= 0 then
            val target = sortedParams(found)
            for i <- Indices(points) do
              if getPoint(queue, i, offset, value) == kResultOk then
                val time = math.max(0, !offset)
                target.normalized = !value
                target match
                  case p: PluginParam =>
                    events.add(EventKind.ParamChange, time, 0, p.param.index, p.param.value.toFloat)
                  case m: MidiControllerParam => MidiControllers.addEvent(events, m.index, time, !value)
                  case _: ProgramParam        => () // the preset is applied: its parameters changed
        q += 1

  private def readEvents(list: Ptr[Byte]): Unit =
    if list != null then
      val count = CFuncPtr.fromPtr[CFuncPtr1[Ptr[Byte], CInt]](method(list, 3)).apply(list)
      val getEvent = CFuncPtr.fromPtr[CFuncPtr3[Ptr[Byte], CInt, Ptr[Byte], CInt]](method(list, 4))
      val e = eventBuf
      val b = e + EventStruct.body
      var i = 0
      while i < count do
        if getEvent(list, i, e) == kResultOk then
          val t = math.max(0, Mem.i32(e, EventStruct.sampleOffset))
          (Mem.i16(e, EventStruct.tpe) & 0xffff) match
            case `kNoteOnEvent` =>
              // NoteOnEvent: channel i16, pitch i16, tuning f32, velocity f32, length i32, noteId i32
              val vel = Mem.f32(b, 8)
              if vel > 0 then events.noteOn(t, Mem.i16(b, 0), Mem.i16(b, 2), vel, Mem.i32(b, 16))
              else events.noteOff(t, Mem.i16(b, 0), Mem.i16(b, 2), 0.5f, Mem.i32(b, 16))
            case `kNoteOffEvent` =>
              // NoteOffEvent: channel i16, pitch i16, velocity f32, noteId i32, tuning f32
              events.noteOff(t, Mem.i16(b, 0), Mem.i16(b, 2), Mem.f32(b, 4), Mem.i32(b, 8))
            case `kPolyPressureEvent` =>
              // PolyPressureEvent: channel i16, pitch i16, pressure f32, noteId i32
              events.add(EventKind.PolyPressure, t, Mem.i16(b, 0), Mem.i16(b, 2), Mem.f32(b, 4), Mem.i32(b, 8))
            case _ => ()
        i += 1

  private def readContext(ctx: Ptr[Byte]): Unit =
    transport.reset()
    transport.sampleRate = sampleRate
    if ctx != null then
      import ProcessContext as C
      val state = Mem.i32(ctx, C.state)
      transport.playing = (state & kPlaying) != 0
      transport.recording = (state & kRecording) != 0
      transport.looping = (state & kCycleActive) != 0
      transport.samplePosition = OptLong(Mem.i64(ctx, C.projectTimeSamples))
      if (state & kTempoValid) != 0 then transport.tempo = OptDouble(Mem.f64(ctx, C.tempo))
      if (state & kTimeSigValid) != 0 then
        transport.setTimeSignature(Mem.i32(ctx, C.timeSigNumerator), Mem.i32(ctx, C.timeSigDenominator))
      else transport.clearTimeSignature()
      if (state & kProjectTimeMusicValid) != 0 then transport.ppqPosition = OptDouble(Mem.f64(ctx, C.projectTimeMusic))
      if (state & kBarPositionValid) != 0 then transport.barStartPpq = OptDouble(Mem.f64(ctx, C.barPositionMusic))
      if (state & kCycleValid) != 0 then transport.setLoop(Mem.f64(ctx, C.cycleStartMusic), Mem.f64(ctx, C.cycleEndMusic))
      else transport.clearLoop()
    else
      transport.clearTimeSignature()
      transport.clearLoop()

  /** Points the [[AudioBuffer]] at the host's channels; buses or channels the host left out read as null. */
  private def connect(data: Ptr[Byte], frames: Int): Unit =
    buffer.setFrames(frames)
    val ins = Mem.ptr(data, ProcessData.inputs)
    val outs = Mem.ptr(data, ProcessData.outputs)
    val nIns = Mem.i32(data, ProcessData.numInputs)
    val nOuts = Mem.i32(data, ProcessData.numOutputs)
    var b = 0
    while b < buffer.inputBuses do
      val off = buffer.inputOffset(b)
      var ch = 0
      while ch < buffer.inputChannels(b) do
        buffer.setInput(off + ch, channel(ins, nIns, b, ch))
        ch += 1
      b += 1
    b = 0
    while b < buffer.outputBuses do
      val off = buffer.outputOffset(b)
      if b < nOuts then Mem.setI64(outs + b * AudioBusBuffers.Size, AudioBusBuffers.silenceFlags, 0L)
      var ch = 0
      while ch < buffer.outputChannels(b) do
        buffer.setOutput(off + ch, channel(outs, nOuts, b, ch))
        ch += 1
      b += 1

  private def channel(buses: Ptr[Byte], n: Int, bus: Int, ch: Int): Ptr[Float] =
    if buses == null || bus >= n then null
    else
      val bb = buses + bus * AudioBusBuffers.Size
      val chans = Mem.ptr(bb, AudioBusBuffers.channelBuffers32)
      if chans == null || ch >= Mem.i32(bb, AudioBusBuffers.numChannels) then null
      else Mem.ptr(chans, ch * 8).asInstanceOf[Ptr[Float]]

  // ---- IEditController ----

  def getParameterInfo(index: Int, out: Ptr[Byte]): Int =
    if index < 0 || index >= controllerParams.size then kInvalidArgument
    else
      import ParameterInfo as P
      val p = controllerParams(index)
      Mem.setI32(out, P.id, p.id)
      Mem.writeUtf16(p.title, out + P.title, 128)
      Mem.writeUtf16(p.title, out + P.shortTitle, 128)
      Mem.writeUtf16(p.units, out + P.units, 128)
      Mem.setI32(out, P.stepCount, p.stepCount)
      Mem.setF64(out, P.defaultNormalizedValue, p.defaultNormalized)
      Mem.setI32(out, P.unitId, 0) // the root unit
      Mem.setI32(out, P.flags, p.flags)
      kResultOk

  def getParamStringByValue(id: Int, normalized: Double, out: Ptr[Byte]): Int =
    paramById(id) match
      case Some(p) =>
        Mem.writeUtf16(p.format(normalized), out, 128)
        kResultOk
      case None => kInvalidArgument

  def getParamValueByString(id: Int, text: Ptr[Byte], out: Ptr[CDouble]): Int =
    if text == null then kInvalidArgument
    else
      paramById(id).flatMap(_.parse(Mem.readUtf16(text))) match
        case Some(n) =>
          !out = n
          kResultOk
        case None => kResultFalse

  def toPlain(id: Int, n: Double): Double = paramById(id).fold(n)(_.toPlain(n))

  def toNormalized(id: Int, v: Double): Double = paramById(id).fold(v)(_.toNormalized(v))

  def getParamNormalized(id: Int): Double = paramById(id).fold(0.0)(_.normalized)

  def setParamNormalized(id: Int, n: Double): Int =
    paramById(id) match
      case Some(p) =>
        p.normalized = n
        // a new program changed other parameters: the host reads them again
        if p.isInstanceOf[ProgramParam] then restartComponent(kParamValuesChanged)
        kResultOk
      case None => kInvalidArgument

  // ---- IMidiMapping ----

  def getMidiControllerAssignment(bus: Int, channel: Int, controller: Int, id: Ptr[CInt]): Int =
    if info.midiInput && bus == 0 && channel >= 0 && channel < MidiControllers.Channels &&
      controller >= 0 && controller < MidiControllers.PerChannel
    then
      !id = MidiControllers.id(MidiControllers.index(channel, controller))
      kResultTrue
    else kResultFalse

  // ---- IUnitInfo: one root unit with the factory presets as its program list ----

  def getUnitCount: Int = 1

  def getUnitInfo(index: Int, out: Ptr[Byte]): Int =
    if index != 0 then kInvalidArgument
    else
      Mem.setI32(out, UnitInfo.id, 0)
      Mem.setI32(out, UnitInfo.parentUnitId, -1)
      Mem.writeUtf16("Root", out + UnitInfo.name, 128)
      Mem.setI32(out, UnitInfo.programListId, if presets.nonEmpty then ProgramParam.ListId else -1)
      kResultOk

  def getProgramListCount: Int = if presets.nonEmpty then 1 else 0

  def getProgramListInfo(index: Int, out: Ptr[Byte]): Int =
    if index != 0 || presets.isEmpty then kInvalidArgument
    else
      Mem.setI32(out, ProgramListInfo.id, ProgramParam.ListId)
      Mem.writeUtf16("Presets", out + ProgramListInfo.name, 128)
      Mem.setI32(out, ProgramListInfo.programCount, presets.size)
      kResultOk

  def getProgramName(listId: Int, index: Int, out: Ptr[Byte]): Int =
    if listId != ProgramParam.ListId || index < 0 || index >= presets.size then kInvalidArgument
    else
      Mem.writeUtf16(presets(index).name, out, 128)
      kResultOk

  def setHandler(h: Ptr[Byte]): Int =
    if h != handler then
      if h != null then Vst3Abi.addRef(h)
      val old = handler
      handler = h
      if old != null then Vst3Abi.release(old)
    kResultOk

  def createView(name: CString): Ptr[Byte] =
    if name == null || fromCString(name) != "editor" then null
    else
      plugin.createEditor() match
        case Some(editor) =>
          val v = Vst3View(this, editor)
          view = Some(v)
          v.addRef()
          v.native
        case None => null

  // ---- calls to the host's IComponentHandler ----

  private[vst3] def beginEdit(id: Int): Unit =
    val h = handler
    if h != null then CFuncPtr.fromPtr[CFuncPtr2[Ptr[Byte], CInt, CInt]](method(h, 3)).apply(h, id)

  private[vst3] def performEdit(id: Int, normalized: Double): Unit =
    val h = handler
    if h != null then CFuncPtr.fromPtr[CFuncPtr3[Ptr[Byte], CInt, CDouble, CInt]](method(h, 4)).apply(h, id, normalized)

  private[vst3] def endEdit(id: Int): Unit =
    val h = handler
    if h != null then CFuncPtr.fromPtr[CFuncPtr2[Ptr[Byte], CInt, CInt]](method(h, 5)).apply(h, id)

  private[vst3] def restartComponent(flags: Int): Unit =
    val h = handler
    if h != null then CFuncPtr.fromPtr[CFuncPtr2[Ptr[Byte], CInt, CInt]](method(h, 6)).apply(h, flags)

  private[vst3] def hostName: String =
    val app = Vst3Abi.queryInterface(hostContext, IHostApplication)
    if app == null then "VST3 host"
    else
      val buf = stackalloc[Byte](256)
      val r = CFuncPtr.fromPtr[CFuncPtr2[Ptr[Byte], Ptr[Byte], CInt]](method(app, 3)).apply(app, buf)
      Vst3Abi.release(app)
      if r == kResultOk then Mem.readUtf16(buf, 128) else "VST3 host"

object Vst3Instance:
  private[vst3] val instances = Handles[Vst3Instance]()

  /** Speaker arrangement bits for a channel count: mono is kSpeakerM (bit 19), others the first n speakers. */
  def arrangement(channels: Int): Long =
    if channels == 1 then 1L << 19 else if channels >= 64 then -1L else (1L << channels) - 1

  /** The instance behind an interface pointer `t` at offset `off` of the object. */
  inline def at(t: Ptr[Byte], inline off: Int): Vst3Instance = instances.get(Mem.ptr(t - off, 32))

  def guard(where: String)(body: => Int): Int =
    try body
    catch
      case NonFatal(e) =>
        System.err.println(s"scalaplugin VST3: exception in $where: $e")
        e.printStackTrace()
        kInternalError

private final class Vst3Host(inst: Vst3Instance) extends PluginHost:
  lazy val name: String = inst.hostName
  def beginEdit(p: Param): Unit = inst.beginEdit(p.hashId)
  def performEdit(p: Param, plain: Double): Unit =
    p.value = plain
    inst.performEdit(p.hashId, p.toNormalized(plain))
  def endEdit(p: Param): Unit = inst.endEdit(p.hashId)
  def latencyChanged(): Unit = inst.restartComponent(Vst3Abi.kLatencyChanged)
  def requestEditorResize(width: Int, height: Int): Boolean = inst.view.exists(_.requestResize(width, height))

/** IBStream helpers: read(buffer, n, &read) is method 3, write(buffer, n, &written) method 4. */
private object Streams:
  def readAll(stream: Ptr[Byte]): Array[Byte] =
    val read = CFuncPtr.fromPtr[CFuncPtr4[Ptr[Byte], Ptr[Byte], CInt, Ptr[CInt], CInt]](method(stream, 3))
    val out = java.io.ByteArrayOutputStream()
    val chunk = 4096
    val buf = Mem.calloc(chunk)
    val n = stackalloc[CInt]()
    var done = false
    while !done do
      !n = 0
      val r = read(stream, buf, chunk, n)
      if r != kResultOk || !n <= 0 then done = true
      else out.write(Mem.bytes(buf, !n))
    Mem.free(buf)
    out.toByteArray

  def writeAll(stream: Ptr[Byte], data: Array[Byte]): Boolean =
    val write = CFuncPtr.fromPtr[CFuncPtr4[Ptr[Byte], Ptr[Byte], CInt, Ptr[CInt], CInt]](method(stream, 4))
    val buf = Mem.calloc(math.max(1, data.length))
    Mem.copyTo(data, buf)
    val n = stackalloc[CInt]()
    var off = 0
    var ok = true
    while ok && off < data.length do
      !n = 0
      ok = write(stream, buf + off, data.length - off, n) == kResultOk && !n > 0
      off += !n
    Mem.free(buf)
    ok
