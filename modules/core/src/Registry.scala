package scalaplugin

import scala.scalanative.unsafe.*

/** The plugins this library exports. Filled once, from the plugin's `scalaplugin_init` export (see [[PluginEntry]]),
  * the first time a host asks a format entry point for them.
  */
object Registry:
  @volatile private var _plugins: IndexedSeq[PluginDescriptor] = null
  @volatile private var pinned = false
  private val lock = new Object

  def plugins: IndexedSeq[PluginDescriptor] =
    // Pinned independently of the list: the runtime's own initialization may have filled it already (`cli` installs).
    if !pinned then
      lock.synchronized {
        if !pinned then
          Native.scalaplugin_pin_self()
          pinned = true
      }
    val p = _plugins
    if p != null then p
    else
      lock.synchronized {
        if _plugins == null then
          Native.scalaplugin_init()
          if _plugins == null then _plugins = IndexedSeq.empty
      }
      _plugins

  /** Called by [[PluginEntry.install]]. */
  def register(descriptors: Seq[PluginDescriptor]): Unit =
    val ids = descriptors.map(_.info.id)
    require(ids.distinct.size == ids.size, s"duplicate plugin ids: ${ids.diff(ids.distinct).mkString(", ")}")
    _plugins = descriptors.toIndexedSeq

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
  *   def main(args: Array[String]): Unit = cli(args)
  * }}}
  *
  * `init` is called once, the first time a host asks for the plugins. `main` lets the bundler print the metadata it
  * needs (LV2 Turtle, VST3 moduleinfo) by running the same code as a host executable.
  */
abstract class PluginEntry(descriptors: PluginDescriptor*):
  final def all: Seq[PluginDescriptor] = descriptors
  final def install(): Unit = Registry.register(descriptors)

  /** Metadata generators by name; `PluginLibrary` in the `plugin` module adds every format's. */
  protected def generators: Map[String, Metadata.Generator] = Map.empty

  /** The metadata command line, see [[Metadata]]. */
  final def cli(args: Array[String]): Unit =
    install()
    Metadata.run(args, descriptors, generators)
