package scalaplugin.vst3

import scalaplugin.*
import Vst3Abi.*

/** A parameter as the VST3 edit controller lists it: one of the plugin's own, or one the wrapper adds (the hidden MIDI
  * controllers of [[MidiControllers]] and the program list's program change). Values are normalized, as VST3 wants.
  */
private[vst3] sealed trait ControllerParam:
  def id: Int
  def title: String
  def units: String = ""
  def stepCount: Int
  def defaultNormalized: Double
  def flags: Int
  def normalized: Double
  def normalized_=(n: Double): Unit
  def format(normalized: Double): String
  def parse(text: String): Option[Double]
  def toPlain(normalized: Double): Double = normalized
  def toNormalized(plain: Double): Double = plain

/** One of the plugin's parameters. */
private[vst3] final class PluginParam(val param: Param) extends ControllerParam:
  def id: Int = param.hashId
  def title: String = param.name
  override def units: String = param.unit
  def stepCount: Int = param.stepCount
  def defaultNormalized: Double = param.toNormalized(param.default)
  def flags: Int =
    Seq(
      param.automatable -> kCanAutomate,
      param.isInstanceOf[ChoiceParam] -> kIsList,
      param.isBypass -> kIsBypass
    ).collect { case (true, flag) => flag }.foldLeft(0)(_ | _)
  def normalized: Double = param.normalized
  def normalized_=(n: Double): Unit = param.normalized = n
  def format(normalized: Double): String = param.format(param.fromNormalized(normalized))
  def parse(text: String): Option[Double] = param.parse(text).map(param.toNormalized)
  override def toPlain(normalized: Double): Double = param.fromNormalized(normalized)
  override def toNormalized(plain: Double): Double = param.toNormalized(plain)

/** A MIDI controller of one channel, see [[MidiControllers]]. */
private[vst3] final class MidiControllerParam(val index: Int) extends ControllerParam:
  @volatile private var value = MidiControllers.default(index)
  def id: Int = MidiControllers.id(index)
  def title: String = MidiControllers.title(index)
  def stepCount: Int = 0
  def defaultNormalized: Double = MidiControllers.default(index)
  def flags: Int = kIsReadOnly | kIsHidden
  def normalized: Double = value
  def normalized_=(n: Double): Unit = value = n
  def format(normalized: Double): String = MidiControllers.format(index, normalized)
  def parse(text: String): Option[Double] = MidiControllers.parse(index, text)

/** The program change parameter of the plugin's program list (its factory presets). Setting it applies the preset. */
private[vst3] final class ProgramParam(plugin: AudioPlugin) extends ControllerParam:
  private val presets = plugin.presets
  def id: Int = ProgramParam.Id
  def title: String = "Program"
  def stepCount: Int = presets.size - 1
  def defaultNormalized: Double = 0
  def flags: Int = kCanAutomate | kIsList | kIsProgramChange
  private def index(normalized: Double): Int =
    math.min(presets.size - 1, math.max(0, math.round(normalized * stepCount).toInt))
  def normalized: Double = if stepCount == 0 then 0 else plugin.currentPreset.toDouble / stepCount
  def normalized_=(n: Double): Unit = plugin.applyPreset(index(n))
  def format(normalized: Double): String = presets(index(normalized)).name
  def parse(text: String): Option[Double] =
    val i = presets.indexWhere(_.name.equalsIgnoreCase(text.trim))
    Option.when(i >= 0)(if stepCount == 0 then 0.0 else i.toDouble / stepCount)

private[vst3] object ProgramParam:
  /** After the MIDI controllers, in the range plugin parameters cannot use. */
  final val Id = Param.ReservedHashBase + MidiControllers.Count

  /** The id of the plugin's only program list. */
  final val ListId = 1
