package scalaplugin

import scala.scalanative.unsafe.*

/** The plugins this library exports. Filled once, from the plugin's `scalaplugin_init` export (see [[PluginEntry]]),
  * the first time a host asks a format entry point for them.
  */
object Registry:
  @volatile private var installed: Option[IndexedSeq[PluginDescriptor]] = None

  /** The plugins, read once by the first format entry point that needs them. */
  lazy val plugins: IndexedSeq[PluginDescriptor] =
    // Runs once the runtime is up, at the host's first call: from then on the library must stay mapped.
    Native.scalaplugin_pin_self()
    if installed.isEmpty then Native.scalaplugin_init()
    installed.getOrElse(IndexedSeq.empty)

  /** Called by [[PluginEntry.install]]. */
  def register(descriptors: Seq[PluginDescriptor]): Unit =
    val ids = descriptors.map(_.info.id)
    require(ids.distinct.size == ids.size, s"duplicate plugin ids: ${ids.diff(ids.distinct).mkString(", ")}")
    installed = Some(descriptors.toIndexedSeq)

  @extern
  private object Native:
    /** Defined by the plugin library with `@exported("scalaplugin_init")`, see [[PluginEntry]]. */
    def scalaplugin_init(): Unit = extern

    /** In `scalaplugin_runtime.c`: keeps the library loaded after the host unloads it, since the Scala Native runtime
      * cannot be torn down.
      */
    def scalaplugin_pin_self(): Unit = extern

/** Base for the object that lists a library's plugins:
  *
  * {{{
  * object Plugins extends PluginEntry(Gain.descriptor):
  *   @exported("scalaplugin_init") def init(): Unit = install()
  * }}}
  *
  * `init` is called once, the first time a host asks for the plugins. The inherited `main` lets the bundler print the
  * metadata it needs (LV2 Turtle, VST3 moduleinfo) by running the same code as a host executable.
  */
abstract class PluginEntry(descriptors: PluginDescriptor*):
  final def all: Seq[PluginDescriptor] = descriptors
  final def install(): Unit = Registry.register(descriptors)

  /** Metadata generators by name; `PluginLibrary` in the `plugin` module adds every format's. */
  protected def generators: Map[String, Metadata.Generator] = Map.empty

  /** The metadata command line, see [[Metadata]]. */
  final def main(args: Array[String]): Unit =
    install()
    Metadata.run(args, descriptors, generators)
