//> using platform native
//> using nativeMultithreading true

import java.nio.file.{Files, Path, Paths, StandardCopyOption}
import java.nio.charset.StandardCharsets.UTF_8
import scala.jdk.CollectionConverters.*

/** Builds a scalaplugin project for several targets and assembles the plugin bundles:
  *
  * {{{
  * scalino run tools/bundle -- <project dir> --name "Scala Gain" [--main-class Plugins]
  *     [--targets host|all|<triple,...>] [--formats vst3,lv2] [--out dist] [--bundle-id io.example.gain]
  * }}}
  *
  * Output:
  *   - `<out>/<Name>.vst3`: one bundle with a binary per target (`Contents/MacOS`, `Contents/x86_64-win`, `arm64-win`,
  *     `x86_64-linux`, `aarch64-linux`) and `Contents/Resources/moduleinfo.json`.
  *   - `<out>/lv2/<triple>/<name>.lv2`: one LV2 bundle per target (LV2 has no multi-architecture bundles).
  */
object Bundle:
  final case class Target(triple: String, vst3Dir: String, ext: String)

  val MacUniversal = Target("universal2-apple-darwin", "MacOS", "")
  val All: Seq[Target] = Seq(
    Target("x86_64-apple-darwin", "MacOS", ""),
    Target("aarch64-apple-darwin", "MacOS", ""),
    Target("x86_64-unknown-linux-gnu", "x86_64-linux", ".so"),
    Target("aarch64-unknown-linux-gnu", "aarch64-linux", ".so"),
    Target("x86_64-pc-windows-gnu", "x86_64-win", ".vst3"),
    Target("aarch64-pc-windows-gnu", "arm64-win", ".vst3")
  )

  final case class Options(
      project: Path,
      name: String,
      mainClass: String = "Plugins",
      targets: String = "host",
      formats: Set[String] = Set("vst3", "lv2"),
      out: Path = Paths.get("dist"),
      bundleId: Option[String] = None,
      version: Option[String] = None
  )

  def main(args: Array[String]): Unit =
    val cli = parse(args.toList)
    val project = cli.project.toAbsolutePath.normalize
    val out = cli.out.toAbsolutePath.normalize
    val work = out.resolve(".work")
    Files.createDirectories(work)
    val fileName = cli.name.filter(_.isLetterOrDigit)
    val lv2Name = cli.name.toLowerCase.map(c => if c.isLetterOrDigit then c else '-')

    // 1. the metadata tool: the same code, linked as a host executable
    val meta = work.resolve("metadata")
    scalino(project, Seq("package", ".", "--main-class", cli.mainClass, "-o", meta.toString))
    // the first plugin's id and version are the bundle's defaults (columns: id, name, VST3 uid, LV2 URI, version)
    val first = capture(Seq(meta.toString, "list"), project).linesIterator.nextOption()
      .getOrElse(sys.error("the library registers no plugin")).split("\t")
    val o = cli.copy(bundleId = cli.bundleId.orElse(Some(first(0))), version = cli.version.orElse(first.lift(4)))

    // 2. the libraries
    val targets = selectTargets(o.targets)
    val macs = targets.filter(_.vst3Dir == "MacOS")
    val builds: Seq[(Target, Path)] =
      (if macs.size == 2 then Seq(MacUniversal) else macs).map(t => t -> buildLibrary(project, o, t, work)) ++
        targets.filterNot(_.vst3Dir == "MacOS").map(t => t -> buildLibrary(project, o, t, work))

    // 3. bundles
    if o.formats("vst3") then
      val vst3 = out.resolve(s"${o.name}.vst3")
      deleteRecursively(vst3)
      val contents = vst3.resolve("Contents")
      for (t, lib) <- builds do
        val dir = contents.resolve(t.vst3Dir)
        Files.createDirectories(dir)
        // macOS loads CFBundleExecutable; Windows and Linux hosts load "<bundle name><ext>"
        val dest = dir.resolve(if t.vst3Dir == "MacOS" then fileName else o.name + t.ext)
        Files.copy(lib, dest, StandardCopyOption.REPLACE_EXISTING)
      if builds.exists(_._1.vst3Dir == "MacOS") then
        Files.writeString(contents.resolve("PkgInfo"), "BNDL????")
        Files.writeString(contents.resolve("Info.plist"), infoPlist(o, fileName))
        codesign(vst3)
      run(Seq(meta.toString, "metadata", "vst3-moduleinfo", contents.resolve("Resources").toString, s"name=${o.name}"), project)
      println(s"wrote $vst3")
    if o.formats("lv2") then
      for (t, lib) <- builds do
        val dir = out.resolve("lv2").resolve(t.triple).resolve(s"$lv2Name.lv2")
        deleteRecursively(dir)
        Files.createDirectories(dir)
        val bin = lv2Name + (if t.ext == ".vst3" then ".dll" else if t.ext.isEmpty then ".dylib" else t.ext)
        Files.copy(lib, dir.resolve(bin), StandardCopyOption.REPLACE_EXISTING)
        if t.vst3Dir == "MacOS" then codesign(dir.resolve(bin))
        run(Seq(meta.toString, "metadata", "lv2", dir.toString, s"binary=$bin"), project)
        println(s"wrote $dir")

  /** Entry points every library exports; the rest of the runtime stays hidden (see scalaplugin_runtime.c). */
  val Exports = Seq("GetPluginFactory", "ModuleEntry", "ModuleExit", "bundleEntry", "bundleExit", "InitDll", "ExitDll", "lv2_descriptor")

  def buildLibrary(project: Path, o: Options, t: Target, work: Path): Path =
    val linking: Seq[String] =
      if t.triple.contains("linux") then
        val script = work.resolve("exports.map")
        Files.writeString(script, Exports.mkString("{ global: ", "; ", "; local: *; };\n"))
        // -u: scalino links Linux objects lazily, so nothing would pull the entry points in (scalino bug, see prompts/)
        (Exports :+ "ScalaNativeInit").map("-Wl,-u," + _) ++ Seq(s"-Wl,--version-script=$script", "-Wl,-Bsymbolic")
      else if t.triple.contains("apple") then
        val list = work.resolve("exports.txt")
        Files.writeString(list, Exports.map("_" + _).mkString("", "\n", "\n"))
        Seq(s"-Wl,-exported_symbols_list,$list")
      else Nil
    val out = work.resolve(t.triple)
    scalino(
      project,
      Seq("package", ".", "--native-target", "dynamic", "--main-class", o.mainClass, "--native-target-triple", t.triple, "-o", out.toString) ++
        linking.flatMap(l => Seq("--native-linking", l)),
      allowFailure = true // scalino looks for the wrong output file name after linking a library (scalino bug)
    )
    if Files.isRegularFile(out) then out
    else
      val linkDir = project.resolve(".scalino-build").resolve(o.mainClass).resolve("link").resolve(t.triple)
      val candidates = Seq(s"lib${o.mainClass}.so", s"lib${o.mainClass}.dylib", s"${o.mainClass}.dll").map(linkDir.resolve)
      candidates.find(Files.isRegularFile(_)).getOrElse(sys.error(s"no library was linked for ${t.triple} in $linkDir"))

  def selectTargets(spec: String): Seq[Target] = spec match
    case "all" => All
    case "host" =>
      val os = System.getProperty("os.name").toLowerCase
      val arch = if System.getProperty("os.arch").matches("aarch64|arm64") then "aarch64" else "x86_64"
      val kind = if os.contains("mac") then "apple-darwin" else if os.contains("win") then "pc-windows-gnu" else "unknown-linux-gnu"
      All.filter(_.triple == s"$arch-$kind")
    case list =>
      list.split(",").toSeq.map(s => All.find(_.triple == s.trim).getOrElse(sys.error(s"unknown target $s")))

  def infoPlist(o: Options, exe: String): String =
    val id = o.bundleId.getOrElse(exe)
    val version = o.version.getOrElse("1.0.0")
    s"""<?xml version="1.0" encoding="UTF-8"?>
       |<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
       |<plist version="1.0">
       |<dict>
       |  <key>CFBundleDevelopmentRegion</key><string>English</string>
       |  <key>CFBundleExecutable</key><string>$exe</string>
       |  <key>CFBundleIdentifier</key><string>$id</string>
       |  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
       |  <key>CFBundleName</key><string>${xml(o.name)}</string>
       |  <key>CFBundlePackageType</key><string>BNDL</string>
       |  <key>CFBundleSignature</key><string>????</string>
       |  <key>CFBundleShortVersionString</key><string>$version</string>
       |  <key>CFBundleVersion</key><string>$version</string>
       |</dict>
       |</plist>
       |""".stripMargin

  private def xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

  /** Ad-hoc signature, needed to load on Apple silicon; only possible where `codesign` exists. */
  def codesign(p: Path): Unit =
    if Files.isExecutable(Paths.get("/usr/bin/codesign")) then run(Seq("/usr/bin/codesign", "--force", "--sign", "-", p.toString), p.getParent)
    else System.err.println(s"warning: not signing $p (no codesign); sign it on a Mac before distributing")

  def scalino(dir: Path, args: Seq[String], allowFailure: Boolean = false): Unit =
    val code = run("scalino" +: args, dir, check = false)
    if code != 0 && !allowFailure then sys.error(s"scalino ${args.mkString(" ")} failed with exit code $code")

  /** Runs `cmd` and returns its standard output. */
  def capture(cmd: Seq[String], dir: Path): String =
    val p = ProcessBuilder(cmd.asJava).directory(dir.toFile).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val text = String(p.getInputStream.readAllBytes(), UTF_8)
    if p.waitFor() != 0 then sys.error(s"${cmd.mkString(" ")} failed with exit code ${p.exitValue}")
    text

  def run(cmd: Seq[String], dir: Path, check: Boolean = true): Int =
    val p = ProcessBuilder(cmd.asJava).directory(dir.toFile).inheritIO().start()
    val code = p.waitFor()
    if check && code != 0 then sys.error(s"${cmd.mkString(" ")} failed with exit code $code")
    code

  def deleteRecursively(p: Path): Unit =
    if Files.exists(p) then
      val s = Files.walk(p)
      try s.sorted(java.util.Comparator.reverseOrder()).forEach(Files.delete(_))
      finally s.close()

  def parse(args: List[String]): Options =
    def loop(as: List[String], o: Options): Options = as match
      case Nil                          => o
      case "--name" :: v :: t           => loop(t, o.copy(name = v))
      case "--main-class" :: v :: t     => loop(t, o.copy(mainClass = v))
      case "--targets" :: v :: t        => loop(t, o.copy(targets = v))
      case "--formats" :: v :: t        => loop(t, o.copy(formats = v.split(",").map(_.trim).toSet))
      case "--out" :: v :: t            => loop(t, o.copy(out = Paths.get(v)))
      case "--bundle-id" :: v :: t      => loop(t, o.copy(bundleId = Some(v)))
      case "--version" :: v :: t        => loop(t, o.copy(version = Some(v)))
      case p :: t if !p.startsWith("-") => loop(t, o.copy(project = Paths.get(p)))
      case other :: _                   => usage(s"unknown option $other")
    val o = loop(args, Options(null, ""))
    if o.project == null || o.name.isEmpty then usage("missing project dir or --name")
    o

  def usage(msg: String): Nothing =
    System.err.println(msg)
    System.err.println(
      "usage: bundle <project dir> --name <Name> [--main-class Plugins] [--targets host|all|triple,...] [--formats vst3,lv2] [--out dist] [--bundle-id id] [--version v]"
    )
    sys.exit(2)
