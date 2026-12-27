package scalaplugin

/** A time signature, e.g. `TimeSignature(6, 8)`. */
final case class TimeSignature(numerator: Int, denominator: Int)

/** The host's loop (cycle) range, in quarter notes from the song start. */
final case class LoopRange(startPpq: Double, endPpq: Double)

/** The host's transport for the current block, updated in place by the format wrappers before each `process` call.
  * Values the host did not provide are empty; reading never allocates.
  *
  * {{{
  * val bpm = transport.tempo.getOrElse(120)
  * for ppq <- transport.ppqPosition do ...
  * transport.timeSignature match
  *   case Some(TimeSignature(n, d)) => ...
  *   case None                      => ...
  * }}}
  */
final class Transport:
  private var _sampleRate = 44100.0
  private var _playing = false
  private var _recording = false
  private var _looping = false
  private var _tempo = OptDouble.empty
  private var _samplePosition = OptLong.empty
  private var _ppqPosition = OptDouble.empty
  private var _barStartPpq = OptDouble.empty
  private var _timeSignature: Option[TimeSignature] = None
  private var _loop: Option[LoopRange] = None

  def sampleRate: Double = _sampleRate
  def playing: Boolean = _playing
  def recording: Boolean = _recording

  /** Whether the host's loop (cycle) is on; see [[loop]] for its range. */
  def looping: Boolean = _looping

  /** Beats per minute. */
  def tempo: OptDouble = _tempo

  /** Position of the first sample of the block, in samples from the song start. */
  def samplePosition: OptLong = _samplePosition

  /** Position of the first sample of the block, in quarter notes from the song start. */
  def ppqPosition: OptDouble = _ppqPosition

  /** Start of the bar that contains the block, in quarter notes. */
  def barStartPpq: OptDouble = _barStartPpq

  def timeSignature: Option[TimeSignature] = _timeSignature
  def loop: Option[LoopRange] = _loop

  // ---- for the format wrappers: setters that do not allocate unless a value changes ----

  private[scalaplugin] def sampleRate_=(v: Double): Unit = _sampleRate = v
  private[scalaplugin] def playing_=(v: Boolean): Unit = _playing = v
  private[scalaplugin] def recording_=(v: Boolean): Unit = _recording = v
  private[scalaplugin] def looping_=(v: Boolean): Unit = _looping = v
  private[scalaplugin] def tempo_=(v: OptDouble): Unit = _tempo = v
  private[scalaplugin] def samplePosition_=(v: OptLong): Unit = _samplePosition = v
  private[scalaplugin] def ppqPosition_=(v: OptDouble): Unit = _ppqPosition = v
  private[scalaplugin] def barStartPpq_=(v: OptDouble): Unit = _barStartPpq = v

  private[scalaplugin] def setTimeSignature(numerator: Int, denominator: Int): Unit =
    _timeSignature match
      case Some(TimeSignature(`numerator`, `denominator`)) => ()
      case _ => _timeSignature = Some(TimeSignature(numerator, denominator))

  private[scalaplugin] def clearTimeSignature(): Unit = _timeSignature = None

  private[scalaplugin] def setLoop(startPpq: Double, endPpq: Double): Unit =
    _loop match
      case Some(LoopRange(`startPpq`, `endPpq`)) => ()
      case _ => _loop = Some(LoopRange(startPpq, endPpq))

  private[scalaplugin] def clearLoop(): Unit = _loop = None

  /** Forgets everything the host said, keeping the sample rate and the last time signature and loop objects. */
  private[scalaplugin] def reset(): Unit =
    _playing = false; _recording = false; _looping = false
    _tempo = OptDouble.empty; _samplePosition = OptLong.empty
    _ppqPosition = OptDouble.empty; _barStartPpq = OptDouble.empty
