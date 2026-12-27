package scalaplugin.dsp

/** Waveforms of [[Oscillator]]. */
enum Waveform:
  case Sine, Saw, Square, Triangle

/** A band-limited oscillator: saw and square use PolyBLEP to remove most aliasing, the triangle integrates the
  * band-limited square. Output -1..1; allocation free.
  *
  * {{{
  * osc.waveform = Waveform.Saw
  * osc.setFrequency(Pitch.noteToHz(note), sampleRate)
  * val s = osc.next()
  * }}}
  */
final class Oscillator:
  var waveform: Waveform = Waveform.Sine
  private var phase = 0.0
  private var inc = 0.0
  private var tri = -1.0 // the triangle's value at phase 0

  def setFrequency(hz: Double, sampleRate: Double): Unit = inc = math.min(0.5, math.max(0.0, hz / sampleRate))

  /** Restarts the cycle at `phase` (0..1). */
  def reset(phase: Double = 0): Unit =
    this.phase = phase - math.floor(phase)
    tri = if this.phase < 0.5 then 4 * this.phase - 1 else 3 - 4 * this.phase

  def next(): Double =
    val p = phase
    val out = waveform match
      case Waveform.Sine   => math.sin(2 * math.Pi * p)
      case Waveform.Saw    => 2 * p - 1 - Oscillator.blep(p, inc)
      case Waveform.Square => square(p)
      case Waveform.Triangle =>
        // leaky integration of the square, scaled to keep the amplitude near 1
        tri = inc * 4 * square(p) + (1 - inc * 0.05) * tri
        tri
    phase = p + inc
    if phase >= 1 then phase -= 1
    out

  private def square(p: Double): Double =
    val q = if p + 0.5 >= 1 then p - 0.5 else p + 0.5
    (if p < 0.5 then 1.0 else -1.0) + Oscillator.blep(p, inc) - Oscillator.blep(q, inc)

object Oscillator:
  /** The PolyBLEP residual at phase `t` for a phase increment `dt`. */
  def blep(t: Double, dt: Double): Double =
    if dt <= 0 then 0
    else if t < dt then
      val x = t / dt
      x + x - x * x - 1
    else if t > 1 - dt then
      val x = (t - 1) / dt
      x * x + x + x + 1
    else 0
