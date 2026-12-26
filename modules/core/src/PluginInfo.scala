package scalaplugin

/** What kind of plugin this is. Hosts use it to sort plugins into menus. */
enum Category:
  case Effect, Instrument, Analyzer, MidiEffect

/** A finer description used by VST3 subcategories and LV2 classes. */
enum Subcategory(val vst3: String, val lv2Class: String):
  case Generic extends Subcategory("", "")
  case Delay extends Subcategory("Delay", "DelayPlugin")
  case Reverb extends Subcategory("Reverb", "ReverbPlugin")
  case Distortion extends Subcategory("Distortion", "DistortionPlugin")
  case Dynamics extends Subcategory("Dynamics", "DynamicsPlugin")
  case Compressor extends Subcategory("Dynamics", "CompressorPlugin")
  case Limiter extends Subcategory("Dynamics", "LimiterPlugin")
  case Gate extends Subcategory("Dynamics", "GatePlugin")
  case Eq extends Subcategory("EQ", "EQPlugin")
  case Filter extends Subcategory("Filter", "FilterPlugin")
  case Modulation extends Subcategory("Modulation", "ModulatorPlugin")
  case Chorus extends Subcategory("Modulation", "ChorusPlugin")
  case Flanger extends Subcategory("Modulation", "FlangerPlugin")
  case Phaser extends Subcategory("Modulation", "PhaserPlugin")
  case PitchShift extends Subcategory("Pitch Shift", "PitchPlugin")
  case Spatial extends Subcategory("Spatial", "SpatialPlugin")
  case Utility extends Subcategory("Tools", "UtilityPlugin")
  case Synth extends Subcategory("Synth", "")
  case Sampler extends Subcategory("Sampler", "")
  case Drum extends Subcategory("Drum", "")

/** An audio bus: a group of channels (mono, stereo, ...). The first input and the first output bus are the main ones,
  * the others are auxiliary (side chains).
  */
final case class Bus(name: String, channels: Int, optional: Boolean = false):
  require(channels > 0, s"bus $name has no channels")

final case class BusLayout(inputs: Seq[Bus], outputs: Seq[Bus]):
  def mainInputChannels: Int = inputs.headOption.fold(0)(_.channels)
  def mainOutputChannels: Int = outputs.headOption.fold(0)(_.channels)
  def totalInputChannels: Int = inputs.map(_.channels).sum
  def totalOutputChannels: Int = outputs.map(_.channels).sum

object BusLayout:
  val Stereo: BusLayout = BusLayout(Seq(Bus("Input", 2)), Seq(Bus("Output", 2)))
  val Mono: BusLayout = BusLayout(Seq(Bus("Input", 1)), Seq(Bus("Output", 1)))
  val StereoInstrument: BusLayout = BusLayout(Nil, Seq(Bus("Output", 2)))
  def stereoWithSidechain: BusLayout =
    BusLayout(Seq(Bus("Input", 2), Bus("Sidechain", 2, optional = true)), Seq(Bus("Output", 2)))

/** Static description of a plugin class, known before any instance exists.
  *
  * @param id
  *   stable reverse-domain identifier, e.g. `com.example.gain`. Never change it after release: hosts store it in
  *   projects. The VST3 class id and the LV2 URI are derived from it unless given.
  */
final case class PluginInfo(
    id: String,
    name: String,
    vendor: String,
    version: String = "1.0.0",
    url: String = "",
    email: String = "",
    description: String = "",
    category: Category = Category.Effect,
    subcategory: Subcategory = Subcategory.Generic,
    buses: BusLayout = BusLayout.Stereo,
    midiInput: Boolean = false,
    midiOutput: Boolean = false,
    vst3ClassId: Option[String] = None,
    lv2Uri: Option[String] = None
):
  require(id.nonEmpty && id.forall(c => c.isLetterOrDigit || c == '.' || c == '-' || c == '_'), s"invalid plugin id: '$id'")

  /** 32 hex digits. */
  def vst3Uid: String =
    vst3ClassId.map(_.filter(_ != '-').toUpperCase).getOrElse(Md5.hex(s"scalaplugin:vst3:$id").toUpperCase)

  def lv2PluginUri: String = lv2Uri.getOrElse(if url.nonEmpty then s"${url.stripSuffix("/")}/$id" else s"urn:scalaplugin:$id")

  def lv2UiUri: String = s"$lv2PluginUri#ui"

  /** Major/minor/micro from [[version]], for LV2's minorVersion/microVersion and VST3's version string. */
  def versionParts: (Int, Int, Int) =
    val nums = version.split("[.-]").toSeq.map(_.takeWhile(_.isDigit)).filter(_.nonEmpty).map(_.toInt) ++ Seq(0, 0, 0)
    (nums(0), nums(1), nums(2))
