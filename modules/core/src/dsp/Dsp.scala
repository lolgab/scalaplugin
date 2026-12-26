package scalaplugin.dsp

/** Decibel conversions. */
object Db:
  /** Gain below this many dB is treated as silence by [[toGain]]. */
  final val MinusInfinity = -100.0

  inline def toGain(db: Float): Float = if db <= MinusInfinity then 0f else math.pow(10.0, db / 20.0).toFloat
  inline def toGain(db: Double): Double = if db <= MinusInfinity then 0.0 else math.pow(10.0, db / 20.0)
  inline def fromGain(gain: Double): Double = if gain <= 0 then MinusInfinity else math.max(MinusInfinity, 20 * math.log10(gain))

/** Removes zipper noise from parameter changes by ramping linearly to the target over a fixed time. Allocation free;
  * call [[prepare]] from `AudioPlugin.prepare`.
  */
final class LinearSmoother(rampMs: Double, initial: Double = 0.0):
  private var current = initial
  private var target = initial
  private var step = 0.0
  private var remaining = 0
  private var rampSamples = 1

  def prepare(sampleRate: Double): Unit =
    rampSamples = math.max(1, (sampleRate * rampMs / 1000).toInt)
    reset(target)

  /** Jumps to `value` without a ramp. */
  def reset(value: Double): Unit =
    current = value; target = value; remaining = 0; step = 0

  def setTarget(value: Double): Unit =
    if value != target then
      target = value
      remaining = rampSamples
      step = (target - current) / rampSamples

  def isSmoothing: Boolean = remaining > 0

  /** The next value of the ramp. */
  inline def next(): Double =
    if remaining > 0 then
      remaining -= 1
      current = if remaining == 0 then target else current + step
    current

  def value: Double = current

/** Like [[LinearSmoother]], but approaches the target exponentially (a one-pole low-pass), which sounds natural for gains
  * and cut-off frequencies.
  */
final class ExpSmoother(timeMs: Double, initial: Double = 0.0):
  private var current = initial
  private var target = initial
  private var coeff = 0.0

  def prepare(sampleRate: Double): Unit =
    coeff = math.exp(-1.0 / math.max(1e-9, sampleRate * timeMs / 1000))

  def reset(value: Double): Unit = { current = value; target = value }
  def setTarget(value: Double): Unit = target = value
  inline def next(): Double =
    current = target + coeff * (current - target)
    current
  def value: Double = current
