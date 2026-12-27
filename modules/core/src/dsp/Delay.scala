package scalaplugin.dsp

/** A circular buffer of past samples, read at whole or fractional delays (linear interpolation). Allocates only in
  * [[prepare]]. One channel per instance.
  *
  * {{{
  * delay.prepare(maxDelaySamples = (sampleRate * 2).toInt)
  * ...
  * val wet = delay.read(delaySamples)
  * delay.push(x + wet * feedback)
  * }}}
  */
final class DelayLine:
  private var buf = new Array[Float](1)
  private var mask = 0
  private var pos = 0

  /** Allocates room for delays up to `maxDelaySamples` and clears the line. */
  def prepare(maxDelaySamples: Int): Unit =
    var size = 1
    while size < maxDelaySamples + 2 do size <<= 1
    buf = new Array[Float](size)
    mask = size - 1
    pos = 0

  def maxDelay: Int = buf.length - 2

  /** Writes the next sample. */
  def push(x: Float): Unit =
    pos = (pos + 1) & mask
    buf(pos) = x

  /** The sample pushed `delay` pushes ago (0 is the last one). */
  def read(delay: Int): Float = buf((pos - math.min(math.max(delay, 0), maxDelay)) & mask)

  /** Like `read(Int)`, between samples. */
  def read(delay: Double): Float =
    val d = math.min(math.max(delay, 0.0), maxDelay.toDouble)
    val whole = d.toInt
    val frac = (d - whole).toFloat
    val a = buf((pos - whole) & mask)
    val b = buf((pos - whole - 1) & mask)
    a + (b - a) * frac

  def reset(): Unit = java.util.Arrays.fill(buf, 0f)
