package scalaplugin

/** A factory preset: values for some of the plugin's parameters, by id. Parameters it does not name keep their value.
  *
  * {{{
  * override def presets = IndexedSeq(
  *   Preset("Init"),
  *   Preset("Dark pad", "wave" -> 1, "cutoff" -> 600, "attack" -> 400, "release" -> 1500)
  * )
  * }}}
  *
  * Hosts list them as VST3 programs and LV2 presets.
  */
final case class Preset(name: String, values: (String, Double)*):
  /** The values by parameter id; the last one wins if an id appears twice. */
  lazy val valuesById: Map[String, Double] = values.toMap
