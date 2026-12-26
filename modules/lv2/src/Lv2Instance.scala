package scalaplugin.lv2

import scala.scalanative.unsafe.*
import scalaplugin.*
import scalaplugin.native.Mem

/** One LV2 plugin instance: owns the [[AudioPlugin]] and translates ports and atoms to its API. */
final class Lv2Instance(descriptor: PluginDescriptor, sampleRate: Double, map: String => Int, maxBlock: Int):
  val plugin: AudioPlugin = descriptor.create()
  private val info = descriptor.info
  private val params = plugin.params
  private val ports = Lv2Ports(info, params)
  private val portData = new Array[Ptr[Byte]](ports.count)
  private val lastControl = Array.fill(params.size)(Float.NaN)

  private val buffer = AudioBuffer(info.buses)
  private val events = Events()
  private val chunkEvents = Events()
  private val transport = Transport()

  private[lv2] val stateKey = map(info.lv2PluginUri + "#state")
  private[lv2] val chunkType = map(Uris.AtomChunk)
  private val sequenceType = map(Uris.AtomSequence)
  private val midiEvent = map(Uris.MidiEvent)
  private val atomObject = map(Uris.AtomObject)
  private val atomBlank = map(Uris.AtomBlank)
  private val atomInt = map(Uris.AtomInt)
  private val atomLong = map(Uris.AtomLong)
  private val atomFloat = map(Uris.AtomFloat)
  private val atomDouble = map(Uris.AtomDouble)
  private val timePosition = map(Uris.TimePosition)
  private val timeFrame = map(Uris.TimeFrame)
  private val timeSpeed = map(Uris.TimeSpeed)
  private val timeBpm = map(Uris.TimeBpm)
  private val timeBar = map(Uris.TimeBar)
  private val timeBarBeat = map(Uris.TimeBarBeat)
  private val timeBeatUnit = map(Uris.TimeBeatUnit)
  private val timeBeatsPerBar = map(Uris.TimeBeatsPerBar)

  // transport state persists between blocks: LV2 hosts send time:Position only when it changes
  private var speed = 0.0
  private var bar = 0.0
  private var barBeat = 0.0
  private var beatsPerBar = 4.0
  private var beatUnit = 4

  plugin.host = Lv2DspHost
  transport.sampleRate = sampleRate

  def connect(port: Int, data: Ptr[Byte]): Unit = if port >= 0 && port < ports.count then portData(port) = data

  def activate(): Unit =
    readControls() // so prepare() sees the initial values and smoothers start there
    plugin.prepare(sampleRate, maxBlock)
    plugin.reset()

  def deactivate(): Unit = plugin.releaseResources()

  // what unconnected audio ports read from (silence) and write to (discarded), one block long
  private val silence = Mem.calloc(maxBlock * 4).asInstanceOf[Ptr[Float]]
  private val scratch = Mem.calloc(maxBlock * 4).asInstanceOf[Ptr[Float]]

  def cleanup(): Unit =
    Mem.free(silence.asInstanceOf[Ptr[Byte]])
    Mem.free(scratch.asInstanceOf[Ptr[Byte]])

  def run(frames: Int): Unit =
    readControls()
    events.clear()
    readEvents(frames)
    var offset = 0
    while offset < frames do
      val n = math.min(maxBlock, frames - offset)
      connectAudio(offset, n)
      if offset == 0 && n == frames then plugin.process(buffer, events, transport)
      else
        sliceEvents(offset, n)
        plugin.process(buffer, chunkEvents, transport)
      advanceTransport(n)
      offset += n
    val lat = portData(ports.latency)
    if lat != null then Mem.setF32(lat, 0, plugin.latencySamples.toFloat)

  private def readControls(): Unit =
    var i = 0
    while i < params.size do
      val p = portData(ports.controlIn + i)
      if p != null then
        val v = Mem.f32(p, 0)
        if v != lastControl(i) then
          lastControl(i) = v
          params(i).value = v
      i += 1

  private def connectAudio(offset: Int, n: Int): Unit =
    buffer.setFrames(n)
    var bus = 0
    var i = 0
    while bus < buffer.inputBuses do
      // a bus counts as connected when all its channels are; unconnected channels read silence
      var connected = true
      var ch = 0
      while ch < buffer.inputChannels(bus) do
        val p = portData(ports.audioIn + i)
        if p == null then connected = false
        buffer.setInput(i, if p == null then silence else (p + offset * 4).asInstanceOf[Ptr[Float]])
        ch += 1
        i += 1
      buffer.setInputConnected(bus, connected)
      bus += 1
    i = 0
    while i < ports.audioOutCount do
      val p = portData(ports.audioOut + i)
      buffer.setOutput(i, if p == null then scratch else (p + offset * 4).asInstanceOf[Ptr[Float]])
      i += 1

  private def sliceEvents(offset: Int, n: Int): Unit =
    chunkEvents.clear()
    var i = 0
    while i < events.size do
      val t = events.time(i)
      if t >= offset && t < offset + n then
        chunkEvents.add(events.kind(i), t - offset, events.channel(i), events.key(i), events.value(i), events.noteId(i))
      i += 1

  private inline def pad8(n: Int): Int = (n + 7) & ~7

  /** Walks the `events_in` atom sequence: MIDI events and time:Position objects. */
  private def readEvents(frames: Int): Unit =
    val seq = portData(ports.eventsIn)
    if seq != null && Mem.i32(seq, 4) == sequenceType then
      val end = 8 + Mem.i32(seq, 0)
      var off = 16 // LV2_Atom header (8) + LV2_Atom_Sequence_Body (unit, pad)
      while off + 16 <= end do
        val ev = seq + off
        val time = math.max(0, math.min(frames - 1, Mem.i64(ev, 0).toInt))
        val bodySize = Mem.i32(ev, 8)
        val bodyType = Mem.i32(ev, 12)
        val data = ev + 16
        if bodyType == midiEvent && bodySize >= 1 && info.midiInput then
          val status = Mem.u8(data, 0)
          val d1 = if bodySize > 1 then Mem.u8(data, 1) else 0
          val d2 = if bodySize > 2 then Mem.u8(data, 2) else 0
          events.addMidi(time, status, d1, d2)
        else if (bodyType == atomObject || bodyType == atomBlank) && Mem.i32(data, 4) == timePosition then
          readPosition(data, bodySize)
        off += 16 + pad8(bodySize)

  private def number(tpe: Int, v: Ptr[Byte]): Double =
    if tpe == atomFloat then Mem.f32(v, 0)
    else if tpe == atomDouble then Mem.f64(v, 0)
    else if tpe == atomInt then Mem.i32(v, 0)
    else if tpe == atomLong then Mem.i64(v, 0).toDouble
    else Double.NaN

  /** An `LV2_Atom_Object` body (id, otype) followed by properties (key, context, value atom). */
  private def readPosition(obj: Ptr[Byte], size: Int): Unit =
    var off = 8
    while off + 16 <= size do
      val p = obj + off
      val key = Mem.i32(p, 0)
      val vSize = Mem.i32(p, 8)
      val v = number(Mem.i32(p, 12), p + 16)
      if !v.isNaN then
        if key == timeFrame then
          transport.samplePosition = v.toLong; transport.hasSamplePosition = true
        else if key == timeSpeed then speed = v
        else if key == timeBpm then
          transport.tempo = v; transport.hasTempo = true
        else if key == timeBar then bar = v
        else if key == timeBarBeat then barBeat = v
        else if key == timeBeatUnit then
          beatUnit = math.max(1, v.toInt); transport.hasTimeSignature = true
        else if key == timeBeatsPerBar then
          beatsPerBar = v; transport.hasTimeSignature = true
      off += 16 + pad8(vSize)
    transport.playing = speed != 0
    transport.timeSigNumerator = math.round(beatsPerBar).toInt
    transport.timeSigDenominator = beatUnit
    val quarterPerBeat = 4.0 / beatUnit
    transport.barStartPpq = bar * beatsPerBar * quarterPerBeat
    transport.ppqPosition = transport.barStartPpq + barBeat * quarterPerBeat
    transport.hasPpqPosition = true
    transport.hasBarStart = true

  private def advanceTransport(n: Int): Unit =
    if transport.playing then
      transport.samplePosition += n
      if transport.hasTempo && transport.hasPpqPosition then
        transport.ppqPosition += n / sampleRate * transport.tempo / 60 * speed

/** The DSP side cannot talk back to an LV2 host: parameters belong to the host's control ports. */
private object Lv2DspHost extends PluginHost:
  def name: String = "LV2"
  def beginEdit(p: Param): Unit = ()
  def performEdit(p: Param, plain: Double): Unit = ()
  def endEdit(p: Param): Unit = ()
  def latencyChanged(): Unit = () // the latency port is written after every run
  def requestEditorResize(width: Int, height: Int): Boolean = false
