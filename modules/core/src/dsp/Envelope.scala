package scalaplugin.dsp

/** The stages of an [[Adsr]]. */
enum AdsrStage:
  case Idle, Attack, Decay, Sustain, Release

/** An attack-decay-sustain-release envelope with linear attack and exponential decay and release, output 0..1.
  * Allocation free.
  *
  * {{{
  * env.prepare(sampleRate)
  * env.set(attackMs = 5, decayMs = 200, sustain = 0.7, releaseMs = 300)
  * env.noteOn(); ...; env.noteOff()
  * val level = env.next()
  * }}}
  */
final class Adsr:
  private var sampleRate = 44100.0
  private var attackStep = 1.0
  private var decayCoeff = 0.0
  private var releaseCoeff = 0.0
  private var sustainLevel = 1.0
  private var level = 0.0
  private var _stage = AdsrStage.Idle

  // exponential segments stop when this close to their goal
  private final val Epsilon = 1e-4

  def prepare(sampleRate: Double): Unit = this.sampleRate = sampleRate

  /** Times are in milliseconds; for decay and release, the time to cover 99.99% of the way. */
  def set(attackMs: Double, decayMs: Double, sustain: Double, releaseMs: Double): Unit =
    attackStep = 1 / math.max(1.0, attackMs * sampleRate / 1000)
    decayCoeff = coeff(decayMs)
    releaseCoeff = coeff(releaseMs)
    sustainLevel = math.min(1.0, math.max(0.0, sustain))

  private def coeff(ms: Double): Double = math.pow(Epsilon, 1 / math.max(1.0, ms * sampleRate / 1000))

  def stage: AdsrStage = _stage
  def isActive: Boolean = _stage != AdsrStage.Idle
  def value: Double = level

  /** Starts the attack from the current level (no click when a voice is retriggered). */
  def noteOn(): Unit = _stage = AdsrStage.Attack

  def noteOff(): Unit = if _stage != AdsrStage.Idle then _stage = AdsrStage.Release

  def reset(): Unit =
    _stage = AdsrStage.Idle
    level = 0

  def next(): Double =
    _stage match
      case AdsrStage.Idle => ()
      case AdsrStage.Attack =>
        level += attackStep
        if level >= 1 then
          level = 1
          _stage = AdsrStage.Decay
      case AdsrStage.Decay =>
        level = sustainLevel + (level - sustainLevel) * decayCoeff
        if level - sustainLevel < Epsilon then
          level = sustainLevel
          _stage = AdsrStage.Sustain
      case AdsrStage.Sustain => level = sustainLevel
      case AdsrStage.Release =>
        level *= releaseCoeff
        if level < Epsilon then reset()
    level
