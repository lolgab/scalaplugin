package scalaplugin

/** Kinds of [[Event]]. */
enum EventKind:
  /** `channel`, `key` (0-127), `value` velocity 0..1, `noteId` (-1 if the host gives none). */
  case NoteOn

  /** Like [[NoteOn]]; `value` is the release velocity. */
  case NoteOff

  /** `channel`, `key`, `value` pressure 0..1, `noteId`. */
  case PolyPressure

  /** `channel`, `key` controller number (0-127), `value` 0..1. */
  case ControlChange

  /** `channel`, `value` pressure 0..1. */
  case ChannelPressure

  /** `channel`, `value` -1..1. */
  case PitchBend

  /** `channel`, `key` program number. */
  case ProgramChange

  /** A parameter change at a sample offset: `param` is the parameter's index in [[AudioPlugin.params]], `value` the
    * plain value. The parameter already holds the block's last value when `process` starts; use these events only for
    * sample-accurate automation.
    */
  case ParamChange

/** One note, MIDI or parameter event of a block. Owned by [[Events]], which reuses it in later blocks: read it during
  * `process` and do not keep it.
  */
final class Event private[scalaplugin] ():
  private var _kind = EventKind.NoteOn
  private var _time = 0
  private var _channel = 0
  private var _key = 0
  private var _noteId = -1
  private var _value = 0f

  def kind: EventKind = _kind

  /** Sample offset in the block. */
  def time: Int = _time
  def channel: Int = _channel

  /** The note, controller or program number. */
  def key: Int = _key
  def noteId: Int = _noteId

  /** Velocity, pressure or controller value (see [[EventKind]]). */
  def value: Float = _value

  /** For [[EventKind.ParamChange]]: the parameter's index in [[AudioPlugin.params]]. */
  def param: Int = _key

  def isNote: Boolean = _kind == EventKind.NoteOn || _kind == EventKind.NoteOff

  private[scalaplugin] def set(kind: EventKind, time: Int, channel: Int, key: Int, value: Float, noteId: Int): Unit =
    _kind = kind; _time = time; _channel = channel; _key = key; _value = value; _noteId = noteId

  override def toString: String = s"Event($kind, time=$time, channel=$channel, key=$key, value=$value, noteId=$noteId)"

/** The events of one block, sorted by time. Preallocated: adding, reading and iterating never allocate.
  *
  * {{{
  * for e <- events do
  *   e.kind match
  *     case EventKind.NoteOn  => noteOn(e.key, e.value)
  *     case EventKind.NoteOff => noteOff(e.key)
  *     case _                 => ()
  * }}}
  */
final class Events(val capacity: Int = 2048):
  private val slots = Array.fill(capacity)(Event())
  private var _size = 0
  private var _dropped = 0

  def size: Int = _size
  def isEmpty: Boolean = _size == 0
  def nonEmpty: Boolean = _size > 0

  /** Events that did not fit in this block. */
  def dropped: Int = _dropped

  def apply(i: Int): Event =
    if i < 0 || i >= _size then throw IndexOutOfBoundsException(s"$i out of 0..${_size - 1}")
    slots(i)

  inline def foreach(inline f: Event => Unit): Unit =
    var i = 0
    while i < size do
      f(slots(i))
      i += 1

  /** The events with `from <= time < until`, in order. */
  inline def foreachBetween(from: Int, until: Int)(inline f: Event => Unit): Unit =
    var i = 0
    while i < size do
      val e = slots(i)
      if e.time >= from && e.time < until then f(e)
      i += 1

  def clear(): Unit =
    _size = 0
    _dropped = 0

  /** Appends an event, keeping the list sorted by time (stable). Returns false when full. */
  def add(kind: EventKind, time: Int, channel: Int, key: Int, value: Float, noteId: Int = -1): Boolean =
    if _size == capacity then
      _dropped += 1
      false
    else
      // the free slot moves down to its place
      val slot = slots(_size)
      var i = _size
      while i > 0 && slots(i - 1).time > time do
        slots(i) = slots(i - 1)
        i -= 1
      slots(i) = slot
      slot.set(kind, time, channel, key, value, noteId)
      _size += 1
      true

  /** Appends a copy of `e`, moved by `shift` samples. */
  def add(e: Event, shift: Int): Boolean = add(e.kind, e.time + shift, e.channel, e.key, e.value, e.noteId)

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

  override def toString: String = (0 until _size).map(slots(_)).mkString("Events(", ", ", ")")
