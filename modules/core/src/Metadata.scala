package scalaplugin

import java.nio.file.{Files, Path, Paths}
import java.nio.charset.StandardCharsets

/** Generates the files a plugin bundle needs besides the binary. The bundler builds the plugin library as a host
  * executable and runs it with these arguments:
  *
  * {{{
  * <exe> metadata <generator> <output dir> [key=value...]
  * <exe> list
  * }}}
  *
  * Generators come from the format modules (LV2 Turtle files, VST3 moduleinfo.json); `PluginLibrary` in the `plugin`
  * module passes all of them. With no arguments it does nothing, so a library linked with a `main` is safe.
  */
object Metadata:
  /** Writes files into `outDir` for `plugins`, given `options` (e.g. `binary=gain.so`). */
  type Generator = (Seq[PluginDescriptor], Path, Map[String, String]) => Unit

  def run(args: Array[String], plugins: Seq[PluginDescriptor], generators: Map[String, Generator]): Unit =
    args.toList match
      case Nil => ()
      case "list" :: Nil =>
        for p <- plugins do println(s"${p.info.id}\t${p.info.name}\t${p.info.vst3Uid}\t${p.info.lv2PluginUri}\t${p.info.version}")
      case "metadata" :: name :: out :: opts =>
        val options = opts.map { o =>
          val i = o.indexOf('=')
          if i < 0 then o -> "" else o.take(i) -> o.drop(i + 1)
        }.toMap
        generators.get(name) match
          case Some(g) =>
            val dir = Paths.get(out)
            Files.createDirectories(dir)
            g(plugins, dir, options)
          case None =>
            System.err.println(s"unknown metadata generator '$name' (known: ${generators.keys.toSeq.sorted.mkString(", ")})")
            sys.exit(2)
      case _ =>
        System.err.println("usage: metadata <generator> <out dir> [key=value...] | list")
        sys.exit(2)

  def writeString(path: Path, s: String): Unit = Files.write(path, s.getBytes(StandardCharsets.UTF_8))
