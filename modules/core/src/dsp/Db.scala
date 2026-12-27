package scalaplugin.dsp

/** Decibel conversions. */
object Db:
  /** Gain below this many dB is treated as silence by [[toGain]]. */
  final val MinusInfinity = -100.0

  inline def toGain(db: Float): Float = if db <= MinusInfinity then 0f else math.pow(10.0, db / 20.0).toFloat
  inline def toGain(db: Double): Double = if db <= MinusInfinity then 0.0 else math.pow(10.0, db / 20.0)
  inline def fromGain(gain: Double): Double =
    if gain <= 0 then MinusInfinity else math.max(MinusInfinity, 20 * math.log10(gain))

/** MIDI note numbers and frequencies. */
object Pitch:
  /** Frequency of MIDI note `note` with A4 (note 69) at `a4` Hz; fractional notes give microtones. */
  inline def noteToHz(note: Double, a4: Double = 440.0): Double = a4 * math.pow(2, (note - 69) / 12)

  inline def hzToNote(hz: Double, a4: Double = 440.0): Double = 69 + 12 * math.log(hz / a4) / math.log(2)
