package scalaplugin.dsp

/** Filter responses shared by [[Biquad]] and [[Svf]]. */
enum FilterType:
  case LowPass, HighPass, BandPass, Notch, Peak, LowShelf, HighShelf, AllPass

/** A second-order IIR filter (transposed direct form II) with the coefficient formulas of the RBJ Audio EQ Cookbook.
  * Holds the state of one channel; use one per channel. Allocation free.
  *
  * {{{
  * val filters = Array.fill(2)(Biquad())
  * override def prepare(sampleRate: Double, maxBlockSize: Int) =
  *   for f <- filters do f.set(FilterType.LowPass, sampleRate, 1000, q = 0.707)
  * ...
  * buffer.out(ch)(i) = filters(ch).process(buffer.in(ch)(i))
  * }}}
  */
final class Biquad:
  private var b0 = 1.0
  private var b1 = 0.0
  private var b2 = 0.0
  private var a1 = 0.0
  private var a2 = 0.0
  private var z1 = 0.0
  private var z2 = 0.0

  /** Sets the response. `q` is the quality factor (0.707 is Butterworth for low and high pass); `gainDb` is used by
    * [[FilterType.Peak]] and the shelves. Keeps the state, so it can be called while processing.
    */
  def set(tpe: FilterType, sampleRate: Double, frequency: Double, q: Double = 0.7071067811865476, gainDb: Double = 0): Unit =
    val f = math.min(math.max(frequency, 1e-3), sampleRate * 0.49)
    val w = 2 * math.Pi * f / sampleRate
    val cosw = math.cos(w)
    val alpha = math.sin(w) / (2 * math.max(q, 1e-6))
    val a = math.pow(10, gainDb / 40)
    // no tuples: this may run on the audio thread
    var nb0 = 0.0; var nb1 = 0.0; var nb2 = 0.0
    var na0 = 1 + alpha; var na1 = -2 * cosw; var na2 = 1 - alpha
    tpe match
      case FilterType.LowPass =>
        nb0 = (1 - cosw) / 2; nb1 = 1 - cosw; nb2 = nb0
      case FilterType.HighPass =>
        nb0 = (1 + cosw) / 2; nb1 = -(1 + cosw); nb2 = nb0
      case FilterType.BandPass =>
        nb0 = alpha; nb1 = 0; nb2 = -alpha
      case FilterType.Notch =>
        nb0 = 1; nb1 = -2 * cosw; nb2 = 1
      case FilterType.AllPass =>
        nb0 = 1 - alpha; nb1 = -2 * cosw; nb2 = 1 + alpha
      case FilterType.Peak =>
        nb0 = 1 + alpha * a; nb1 = -2 * cosw; nb2 = 1 - alpha * a
        na0 = 1 + alpha / a; na2 = 1 - alpha / a
      case FilterType.LowShelf =>
        val s = 2 * math.sqrt(a) * alpha
        nb0 = a * ((a + 1) - (a - 1) * cosw + s); nb1 = 2 * a * ((a - 1) - (a + 1) * cosw)
        nb2 = a * ((a + 1) - (a - 1) * cosw - s)
        na0 = (a + 1) + (a - 1) * cosw + s; na1 = -2 * ((a - 1) + (a + 1) * cosw); na2 = (a + 1) + (a - 1) * cosw - s
      case FilterType.HighShelf =>
        val s = 2 * math.sqrt(a) * alpha
        nb0 = a * ((a + 1) + (a - 1) * cosw + s); nb1 = -2 * a * ((a - 1) + (a + 1) * cosw)
        nb2 = a * ((a + 1) + (a - 1) * cosw - s)
        na0 = (a + 1) - (a - 1) * cosw + s; na1 = 2 * ((a - 1) - (a + 1) * cosw); na2 = (a + 1) - (a - 1) * cosw - s
    b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0

  /** Filters one sample. */
  inline def process(x: Float): Float = process(x.toDouble).toFloat

  def process(x: Double): Double =
    val y = b0 * x + z1
    z1 = b1 * x - a1 * y + z2
    z2 = b2 * x - a2 * y
    y

  /** Magnitude of the response at `frequency`, e.g. to draw it. */
  def magnitude(frequency: Double, sampleRate: Double): Double =
    val w = 2 * math.Pi * frequency / sampleRate
    val c1 = math.cos(w); val s1 = math.sin(w); val c2 = math.cos(2 * w); val s2 = math.sin(2 * w)
    val nr = b0 + b1 * c1 + b2 * c2
    val ni = -(b1 * s1 + b2 * s2)
    val dr = 1 + a1 * c1 + a2 * c2
    val di = -(a1 * s1 + a2 * s2)
    math.sqrt((nr * nr + ni * ni) / (dr * dr + di * di))

  def reset(): Unit =
    z1 = 0; z2 = 0

/** A state variable filter (Andrew Simper's trapezoidal SVF): stays stable and clean while the cut-off is modulated
  * every sample, unlike a [[Biquad]]. One channel per instance; allocation free.
  */
final class Svf:
  private var a1 = 0.0
  private var a2 = 0.0
  private var a3 = 0.0
  private var k = 1.0
  private var m0 = 0.0
  private var m1 = 0.0
  private var m2 = 1.0
  private var ic1 = 0.0
  private var ic2 = 0.0

  /** Sets the response; [[FilterType.LowShelf]], [[FilterType.HighShelf]] and [[FilterType.Peak]] use `gainDb`. Cheap
    * enough to call every sample.
    */
  def set(tpe: FilterType, sampleRate: Double, frequency: Double, q: Double = 0.7071067811865476, gainDb: Double = 0): Unit =
    val f = math.min(math.max(frequency, 1e-3), sampleRate * 0.49)
    val a = math.pow(10, gainDb / 40)
    val g0 = math.tan(math.Pi * f / sampleRate)
    import FilterType.*
    val g = tpe match
      case LowShelf  => g0 / math.sqrt(a)
      case HighShelf => g0 * math.sqrt(a)
      case _         => g0
    k = tpe match
      case Peak => 1 / (math.max(q, 1e-6) * a)
      case _    => 1 / math.max(q, 1e-6)
    a1 = 1 / (1 + g * (g + k)); a2 = g * a1; a3 = g * a2
    // output = m0 * input + m1 * band + m2 * low
    tpe match
      case LowPass   => m0 = 0; m1 = 0; m2 = 1
      case HighPass  => m0 = 1; m1 = -k; m2 = -1
      case BandPass  => m0 = 0; m1 = 1; m2 = 0
      case Notch     => m0 = 1; m1 = -k; m2 = 0
      case AllPass   => m0 = 1; m1 = -2 * k; m2 = 0
      case Peak      => m0 = 1; m1 = k * (a * a - 1); m2 = 0
      case LowShelf  => m0 = 1; m1 = k * (a - 1); m2 = a * a - 1
      case HighShelf => m0 = a * a; m1 = k * (1 - a) * a; m2 = 1 - a * a

  inline def process(x: Float): Float = process(x.toDouble).toFloat

  def process(x: Double): Double =
    val v3 = x - ic2
    val v1 = a1 * ic1 + a2 * v3
    val v2 = ic2 + a2 * ic1 + a3 * v3
    ic1 = 2 * v1 - ic1
    ic2 = 2 * v2 - ic2
    m0 * x + m1 * v1 + m2 * v2

  def reset(): Unit =
    ic1 = 0; ic2 = 0

/** A one-pole low-pass, e.g. for smoothing control signals or a gentle tone control. */
final class OnePole:
  private var b = 1.0
  private var z = 0.0

  def set(sampleRate: Double, frequency: Double): Unit =
    b = 1 - math.exp(-2 * math.Pi * math.min(frequency, sampleRate * 0.49) / sampleRate)

  inline def process(x: Float): Float = process(x.toDouble).toFloat

  def process(x: Double): Double =
    z += b * (x - z)
    z

  def reset(value: Double = 0): Unit = z = value
