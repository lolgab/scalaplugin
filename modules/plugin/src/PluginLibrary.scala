package scalaplugin

/** The object that lists a library's plugins, with every plugin format linked in:
  *
  * {{{
  * object Plugins extends PluginLibrary(Gain.descriptor):
  *   @exported("scalaplugin_init") def init(): Unit = install()
  *   def main(args: Array[String]): Unit = cli(args)
  * }}}
  */
abstract class PluginLibrary(descriptors: PluginDescriptor*) extends PluginEntry(descriptors*):
  override protected def generators: Map[String, Metadata.Generator] = Map(
    "lv2" -> lv2.Lv2Turtle.generator,
    "vst3-moduleinfo" -> vst3.Vst3.moduleInfoGenerator
  )
