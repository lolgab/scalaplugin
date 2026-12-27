package scalaplugin

import java.util.concurrent.atomic.AtomicLong

/** How a parameter's plain range maps to the normalized 0..1 range hosts automate. */
enum Mapping:
  case Linear

  /** `normalized = ((plain - min) / (max - min)) ^ (1 / skew)`: skew < 1 gives more resolution near `min`. */
  case Skewed(skew: Double)

  /** Logarithmic, for frequencies and times. Needs `min > 0`. */
  case Logarithmic

/** A plugin parameter. Each plugin instance owns its parameters; the host and the editor change them, the audio thread
  * reads them. Values are stored atomically, so every method here is safe from any thread and never allocates, except
  * [[format]] and [[parse]].
  *
  * @param id
  *   stable identifier: a C identifier (letters, digits, `_`), used as LV2 port symbol and hashed into the VST3 ParamID.
  *   Never change it after release.
  */
sealed abstract class Param(val id: String, val name: String, val unit: String):
  require(
    id.nonEmpty && (id.head.isLetter || id.head == '_') && id.forall(c => c.isLetterOrDigit || c == '_') &&
      id.forall(_ < 128),
    s"parameter id must be an ASCII C identifier: '$id'"
  )

  def min: Double
  def max: Double
  def default: Double

  /** 0 for a continuous parameter, else the number of steps (values - 1). */
  def stepCount: Int

  def automatable: Boolean = true

  /** Whether this is the plugin's bypass switch, see [[BoolParam.bypass]]. */
  def isBypass: Boolean = false

  private[scalaplugin] var index: Int = -1
  private val bits = new AtomicLong(java.lang.Double.doubleToRawLongBits(default))

  /** The VST3 ParamID: a 31-bit hash of [[id]]. */
  final def hashId: Int = Param.hash(id)

  /** The current plain value. */
  final def value: Double = java.lang.Double.longBitsToDouble(bits.get())
  final def value_=(plain: Double): Unit = bits.set(java.lang.Double.doubleToRawLongBits(clamp(plain)))

  final def normalized: Double = toNormalized(value)
  final def normalized_=(n: Double): Unit = value = fromNormalized(n)

  def toNormalized(plain: Double): Double
  def fromNormalized(normalized: Double): Double

  final def clamp(plain: Double): Double =
    if plain.isNaN then default else if plain < min then min else if plain > max then max else plain

  /** Text shown by hosts. */
  def format(plain: Double): String
  def parse(text: String): Option[Double]

  final def formatWithUnit(plain: Double): String = if unit.isEmpty then format(plain) else s"${format(plain)} $unit"

object Param:
  /** FNV-1a, folded to 31 bits: VST3 reserves ParamIDs with the high bit set for hosts. */
  def hash(s: String): Int =
    var h = 0x811c9dc5
    for c <- s.getBytes("UTF-8") do h = (h ^ (c & 0xff)) * 0x01000193
    h & 0x7fffffff

  /** ParamIDs the VST3 wrapper keeps for MIDI controllers (`IMidiMapping`): 16 channels x 130 controllers. */
  final val ReservedHashBase = 0x7fff0000

  def isReservedHash(h: Int): Boolean = h >= ReservedHashBase

  private[scalaplugin] def clamp01(n: Double): Double = if n.isNaN || n < 0 then 0 else if n > 1 then 1 else n

final class FloatParam(
    id: String,
    name: String,
    val min: Double,
    val max: Double,
    val default: Double,
    unit: String = "",
    val mapping: Mapping = Mapping.Linear,
    val decimals: Int = 2,
    override val automatable: Boolean = true
) extends Param(id, name, unit):
  require(max > min, s"$id: max must be greater than min")
  require(default >= min && default <= max, s"$id: default out of range")
  require(mapping != Mapping.Logarithmic || min > 0, s"$id: a logarithmic parameter needs min > 0")

  def stepCount: Int = 0

  /** The value as a Float, for DSP code. */
  def float: Float = value.toFloat

  def toNormalized(plain: Double): Double =
    val p = clamp(plain)
    Param.clamp01(mapping match
      case Mapping.Linear       => (p - min) / (max - min)
      case Mapping.Skewed(skew) => math.pow((p - min) / (max - min), 1.0 / skew)
      case Mapping.Logarithmic  => math.log(p / min) / math.log(max / min))

  def fromNormalized(normalized: Double): Double =
    val n = Param.clamp01(normalized)
    clamp(mapping match
      case Mapping.Linear       => min + n * (max - min)
      case Mapping.Skewed(skew) => min + math.pow(n, skew) * (max - min)
      case Mapping.Logarithmic  => min * math.pow(max / min, n))

  def format(plain: Double): String =
    val p = clamp(plain)
    if decimals <= 0 then math.round(p).toString else String.format(s"%.${decimals}f", p)

  def parse(text: String): Option[Double] =
    val t = text.trim.stripSuffix(unit).trim
    try Some(clamp(t.toDouble))
    catch case _: NumberFormatException => None

final class IntParam(
    id: String,
    name: String,
    val minInt: Int,
    val maxInt: Int,
    val defaultInt: Int,
    unit: String = "",
    override val automatable: Boolean = true
) extends Param(id, name, unit):
  require(maxInt > minInt, s"$id: max must be greater than min")
  require(defaultInt >= minInt && defaultInt <= maxInt, s"$id: default out of range")
  def min: Double = minInt
  def max: Double = maxInt
  def default: Double = defaultInt
  def stepCount: Int = maxInt - minInt
  def int: Int = math.round(value).toInt
  def toNormalized(plain: Double): Double = (math.round(clamp(plain)) - min) / (max - min)
  def fromNormalized(normalized: Double): Double =
    math.min(max, min + math.floor(Param.clamp01(normalized) * (stepCount + 1)))
  def format(plain: Double): String = math.round(clamp(plain)).toString
  def parse(text: String): Option[Double] = text.trim.stripSuffix(unit).trim.toIntOption.map(i => clamp(i.toDouble))

final class BoolParam(
    id: String,
    name: String,
    val defaultBool: Boolean,
    override val automatable: Boolean = true,
    override val isBypass: Boolean = false
) extends Param(id, name, ""):
  def min: Double = 0
  def max: Double = 1
  def default: Double = if defaultBool then 1 else 0
  def stepCount: Int = 1
  def bool: Boolean = value >= 0.5
  def toNormalized(plain: Double): Double = if plain >= 0.5 then 1 else 0
  def fromNormalized(normalized: Double): Double = if normalized >= 0.5 then 1 else 0
  def format(plain: Double): String = if plain >= 0.5 then "On" else "Off"
  def parse(text: String): Option[Double] = text.trim.toLowerCase match
    case "on" | "true" | "1" | "yes"  => Some(1)
    case "off" | "false" | "0" | "no" => Some(0)
    case _                            => None

object BoolParam:
  /** The plugin's bypass switch. Hosts show it as their bypass button (VST3 `kIsBypass`, LV2 `lv2:enabled`), and while
    * it is on the framework calls [[AudioPlugin.processBypassed]] instead of `process`.
    */
  def bypass(id: String = "bypass", name: String = "Bypass"): BoolParam =
    BoolParam(id, name, defaultBool = false, isBypass = true)

final class ChoiceParam(
    id: String,
    name: String,
    val choices: IndexedSeq[String],
    val defaultIndex: Int = 0,
    override val automatable: Boolean = true
) extends Param(id, name, ""):
  require(choices.size >= 2, s"$id: a choice needs at least two options")
  require(defaultIndex >= 0 && defaultIndex < choices.size, s"$id: default out of range")
  def min: Double = 0
  def max: Double = choices.size - 1
  def default: Double = defaultIndex
  def stepCount: Int = choices.size - 1
  def selected: Int = math.round(value).toInt
  def toNormalized(plain: Double): Double = math.round(clamp(plain)) / max
  def fromNormalized(normalized: Double): Double = math.min(max, math.floor(Param.clamp01(normalized) * choices.size))
  def format(plain: Double): String = choices(math.round(clamp(plain)).toInt)
  def parse(text: String): Option[Double] =
    val i = choices.indexWhere(_.equalsIgnoreCase(text.trim))
    if i >= 0 then Some(i.toDouble) else text.trim.toIntOption.filter(i => i >= 0 && i < choices.size).map(_.toDouble)
