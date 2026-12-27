package scalaplugin.dsp

/** Removes zipper noise from parameter changes by ramping linearly to the target over a fixed time. Allocation free;
  * call [[prepare]] from `AudioPlugin.prepare`, set [[target]] once per block and call [[next]] once per sample.
  */
final class LinearSmoother(rampMs: Double, initial: Double = 0.0):
  private var current = initial
  private var _target = initial
  private var step = 0.0
  private var remaining = 0
  private var rampSamples = 1

  def prepare(sampleRate: Double): Unit =
    rampSamples = math.max(1, (sampleRate * rampMs / 1000).toInt)
    reset(_target)

  /** Jumps to `value` without a ramp. */
  def reset(value: Double): Unit =
    current = value; _target = value; remaining = 0; step = 0

  def target: Double = _target
  def target_=(value: Double): Unit =
    if value != _target then
      _target = value
      remaining = rampSamples
      step = (_target - current) / rampSamples

  def isSmoothing: Boolean = remaining > 0

  /** The next value of the ramp. */
  inline def next(): Double =
    if remaining > 0 then
      remaining -= 1
      current = if remaining == 0 then _target else current + step
    current

  def value: Double = current

/** Like [[LinearSmoother]], but approaches the target exponentially (a one-pole low-pass), which sounds natural for gains
  * and cut-off frequencies. `timeMs` is the time constant: after it the value has covered 63% of the way.
  */
final class ExpSmoother(timeMs: Double, initial: Double = 0.0):
  private var current = initial
  private var coeff = 0.0

  var target: Double = initial

  def prepare(sampleRate: Double): Unit =
    coeff = math.exp(-1.0 / math.max(1e-9, sampleRate * timeMs / 1000))

  def reset(value: Double): Unit =
    current = value; target = value

  inline def next(): Double =
    current = target + coeff * (current - target)
    current

  def value: Double = current
