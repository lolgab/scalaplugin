package scalaplugin

/** Kinds of [[Events]] entries. */
object EventKind:
  final val NoteOn = 0
  final val NoteOff = 1
  final val PolyPressure = 2
  final val ControlChange = 3
  final val ChannelPressure = 4
  final val PitchBend = 5
  final val ProgramChange = 6

  /** A parameter change at a sample offset: `param` is the parameter's index in [[AudioPlugin.params]], `value` the
    * plain value. The parameter already holds the block's last value when `process` starts; use these events only for
    * sample-accurate automation.
    */
  final val ParamChange = 7

/** A preallocated, time-ordered list of note, MIDI and parameter events for one block. Struct of arrays, so reading and
  * writing never allocates.
  *
  * Fields by kind:
  *   - NoteOn/NoteOff: `channel`, `key` (0-127), `value` velocity 0..1, `noteId` (-1 if the host gives none)
  *   - PolyPressure: `channel`, `key`, `value` 0..1
  *   - ControlChange: `channel`, `key` controller number, `value` 0..1
  *   - ChannelPressure: `channel`, `value` 0..1
  *   - PitchBend: `channel`, `value` -1..1
  *   - ProgramChange: `channel`, `key` program
  *   - ParamChange: `key` parameter index, `value` plain value
  */
final class Events(val capacity: Int = 2048):
  private val _kind = new Array[Int](capacity)
  private val _time = new Array[Int](capacity)
  private val _channel = new Array[Int](capacity)
  private val _key = new Array[Int](capacity)
  private val _noteId = new Array[Int](capacity)
  private val _value = new Array[Float](capacity)
  private var _size = 0
  private var _dropped = 0

  def size: Int = _size
  def isEmpty: Boolean = _size == 0

  /** Events that did not fit in this block. */
  def dropped: Int = _dropped

  inline def kind(i: Int): Int = _kind(i)

  /** Sample offset in the block. */
  inline def time(i: Int): Int = _time(i)
  inline def channel(i: Int): Int = _channel(i)
  inline def key(i: Int): Int = _key(i)
  inline def noteId(i: Int): Int = _noteId(i)
  inline def value(i: Int): Float = _value(i)
  inline def param(i: Int): Int = _key(i)

  def clear(): Unit =
    _size = 0
    _dropped = 0

  /** Appends an event, keeping the list sorted by time (stable). Returns false when full. */
  def add(kind: Int, time: Int, channel: Int, key: Int, value: Float, noteId: Int = -1): Boolean =
    if _size == capacity then
      _dropped += 1
      false
    else
      var i = _size
      while i > 0 && _time(i - 1) > time do
        move(i - 1, i)
        i -= 1
      _kind(i) = kind; _time(i) = time; _channel(i) = channel; _key(i) = key; _value(i) = value; _noteId(i) = noteId
      _size += 1
      true

  def noteOn(time: Int, channel: Int, key: Int, velocity: Float, noteId: Int = -1): Boolean =
    add(EventKind.NoteOn, time, channel, key, velocity, noteId)
  def noteOff(time: Int, channel: Int, key: Int, velocity: Float, noteId: Int = -1): Boolean =
    add(EventKind.NoteOff, time, channel, key, velocity, noteId)

  /** Decodes a 1-3 byte MIDI 1.0 channel message. Other messages are ignored. */
  def addMidi(time: Int, status: Int, data1: Int, data2: Int): Boolean =
    val ch = status & 0x0f
    (status & 0xf0) match
      case 0x90 if data2 > 0 => noteOn(time, ch, data1, data2 / 127f)
      case 0x90              => noteOff(time, ch, data1, 0.5f)
      case 0x80              => noteOff(time, ch, data1, data2 / 127f)
      case 0xa0              => add(EventKind.PolyPressure, time, ch, data1, data2 / 127f)
      case 0xb0              => add(EventKind.ControlChange, time, ch, data1, data2 / 127f)
      case 0xc0              => add(EventKind.ProgramChange, time, ch, data1, 0f)
      case 0xd0              => add(EventKind.ChannelPressure, time, ch, 0, data1 / 127f)
      case 0xe0 =>
        val v = ((data2 << 7) | data1) - 8192
        add(EventKind.PitchBend, time, ch, 0, if v < 0 then v / 8192f else v / 8191f)
      case _ => false

  private def move(from: Int, to: Int): Unit =
    _kind(to) = _kind(from); _time(to) = _time(from); _channel(to) = _channel(from)
    _key(to) = _key(from); _value(to) = _value(from); _noteId(to) = _noteId(from)
