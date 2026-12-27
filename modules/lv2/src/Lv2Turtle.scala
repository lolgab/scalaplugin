package scalaplugin.lv2

import java.nio.file.Path
import scalaplugin.*

/** Writes an LV2 bundle's `manifest.ttl` and the plugin descriptions (`plugins.ttl`). */
object Lv2Turtle:
  val Prefixes: String =
    """@prefix atom: <http://lv2plug.in/ns/ext/atom#> .
      |@prefix bufsz: <http://lv2plug.in/ns/ext/buf-size#> .
      |@prefix doap: <http://usefulinc.com/ns/doap#> .
      |@prefix foaf: <http://xmlns.com/foaf/0.1/> .
      |@prefix lv2: <http://lv2plug.in/ns/lv2core#> .
      |@prefix midi: <http://lv2plug.in/ns/ext/midi#> .
      |@prefix opts: <http://lv2plug.in/ns/ext/options#> .
      |@prefix pprops: <http://lv2plug.in/ns/ext/port-props#> .
      |@prefix pset: <http://lv2plug.in/ns/ext/presets#> .
      |@prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
      |@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
      |@prefix state: <http://lv2plug.in/ns/ext/state#> .
      |@prefix time: <http://lv2plug.in/ns/ext/time#> .
      |@prefix units: <http://lv2plug.in/ns/extensions/units#> .
      |@prefix urid: <http://lv2plug.in/ns/ext/urid#> .
      |""".stripMargin

  /** The metadata generator: `binary=<file name of the library in the bundle>`. */
  val generator: Metadata.Generator = (plugins, dir, options) =>
    val binary = options.getOrElse("binary", sys.error("lv2: missing binary=<library file name>"))
    Metadata.writeString(dir.resolve("manifest.ttl"), manifest(plugins, binary))
    Metadata.writeString(dir.resolve("plugins.ttl"), plugins.map(describe).mkString(Prefixes + "\n", "\n", ""))
    if plugins.exists(_.prototype.presets.nonEmpty) then
      Metadata.writeString(dir.resolve("presets.ttl"), plugins.map(presets).mkString(Prefixes + "\n", "", ""))

  def manifest(plugins: Seq[PluginDescriptor], binary: String): String =
    val sb = StringBuilder(Prefixes).append('\n')
    for d <- plugins do
      val uri = d.info.lv2PluginUri
      sb.append(s"<$uri>\n")
      sb.append("    a lv2:Plugin ;\n")
      sb.append(s"    lv2:binary <$binary> ;\n")
      sb.append("    rdfs:seeAlso <plugins.ttl> .\n\n")
      for presetUri <- presetUris(d) do
        sb.append(s"<$presetUri>\n    a pset:Preset ;\n    lv2:appliesTo <$uri> ;\n    rdfs:seeAlso <presets.ttl> .\n\n")
    sb.toString

  /** One URI per preset, from its name, so that renaming another preset or reordering keeps hosts' references. */
  def presetUris(d: PluginDescriptor): IndexedSeq[String] =
    val slugs = d.prototype.presets.map(_.name.toLowerCase.map(c => if c.isLetterOrDigit then c else '-'))
    slugs.zipWithIndex.map { (slug, i) =>
      val unique = if slugs.count(_ == slug) > 1 then s"$slug-$i" else slug
      s"${d.info.lv2PluginUri}#preset-$unique"
    }

  /** The presets of a plugin as `pset:Preset`s that set its control ports. */
  def presets(d: PluginDescriptor): String =
    val params = d.params
    d.prototype.presets.zip(presetUris(d)).map { (preset, uri) =>
      val ports = params.flatMap { p =>
        preset.valuesById.get(p.id).map { v =>
          val value = if p.isBypass then 1 - p.clamp(v) else p.clamp(v) // the "enabled" port is inverted
          s"[ lv2:symbol ${str(p.id)} ; pset:value ${num(value)} ]"
        }
      }
      val portLine = if ports.isEmpty then "" else ports.mkString(" ;\n    lv2:port ", " , ", "")
      s"<$uri>\n    a pset:Preset ;\n    lv2:appliesTo <${d.info.lv2PluginUri}> ;\n    rdfs:label ${str(preset.name)}$portLine .\n\n"
    }.mkString

  def describe(d: PluginDescriptor): String =
    val info = d.info
    val params = d.params
    val ports = Lv2Ports(info, params)
    val (_, minor, micro) = info.versionParts
    val sb = StringBuilder()
    val classes = Seq("lv2:Plugin") ++ (info.category match
      case Category.Instrument => Seq("lv2:InstrumentPlugin")
      case Category.Analyzer   => Seq("lv2:AnalyserPlugin")
      case Category.MidiEffect => Seq("lv2:MIDIPlugin")
      case Category.Effect     => Nil) ++ Option(info.subcategory.lv2Class).filter(_.nonEmpty).map("lv2:" + _)
    sb.append(s"<${info.lv2PluginUri}>\n")
    sb.append(s"    a ${classes.distinct.mkString(", ")} ;\n")
    sb.append(s"    doap:name ${str(info.name)} ;\n")
    if info.description.nonEmpty then sb.append(s"    rdfs:comment ${str(info.description)} ;\n")
    sb.append(s"    doap:maintainer [\n        foaf:name ${str(info.vendor)}")
    if info.url.nonEmpty then sb.append(s" ;\n        foaf:homepage <${info.url}>")
    if info.email.nonEmpty then sb.append(s" ;\n        foaf:mbox <mailto:${info.email}>")
    sb.append("\n    ] ;\n")
    sb.append(s"    lv2:minorVersion $minor ;\n    lv2:microVersion $micro ;\n")
    sb.append("    lv2:optionalFeature lv2:hardRTCapable, opts:options, urid:map ;\n")
    sb.append("    opts:supportedOption bufsz:maxBlockLength, bufsz:nominalBlockLength ;\n")
    sb.append("    lv2:extensionData state:interface ;\n")
    val portDescs = Seq.newBuilder[String]
    val optional = ports.audioPortOptional
    for ((sym, name, input), i) <- ports.audioPorts.zipWithIndex do
      val extra = if optional(i) then Seq("lv2:portProperty lv2:connectionOptional") else Nil
      portDescs += port(i, if input then "lv2:InputPort, lv2:AudioPort" else "lv2:OutputPort, lv2:AudioPort", sym, name, extra)
    for (p, i) <- params.zipWithIndex do
      // LV2 has an "enabled" port where VST3 has bypass: the port is the parameter inverted
      val name = if p.isBypass then "Enabled" else p.name
      portDescs += port(ports.controlIn + i, "lv2:InputPort, lv2:ControlPort", p.id, name, control(p))
    portDescs += port(
      ports.latency,
      "lv2:OutputPort, lv2:ControlPort",
      "latency",
      "Latency",
      Seq("lv2:designation lv2:latency", "lv2:portProperty lv2:reportsLatency, lv2:integer, pprops:notOnGUI", "units:unit units:frame")
    )
    val supports = (if info.midiInput then Seq("midi:MidiEvent") else Nil) :+ "time:Position"
    portDescs += port(
      ports.eventsIn,
      "lv2:InputPort, atom:AtomPort",
      "events_in",
      "Events",
      Seq(
        "atom:bufferType atom:Sequence",
        s"atom:supports ${supports.mkString(", ")}",
        "lv2:designation lv2:control",
        "lv2:portProperty lv2:connectionOptional"
      )
    )
    sb.append(portDescs.result().mkString("    lv2:port ", " , ", " .\n"))
    sb.toString

  private def port(index: Int, classes: String, symbol: String, name: String, extra: Seq[String]): String =
    val props = Seq(s"a $classes", s"lv2:index $index", s"lv2:symbol ${str(symbol)}", s"lv2:name ${str(name)}") ++ extra
    props.mkString("[\n        ", " ;\n        ", "\n    ]")

  private def control(p: Param): Seq[String] = if p.isBypass then enabled(p) else regular(p)

  private def enabled(p: Param): Seq[String] = Seq(
    s"lv2:default ${num(1 - p.default)}",
    "lv2:minimum 0.0",
    "lv2:maximum 1.0",
    "lv2:designation lv2:enabled",
    "lv2:portProperty lv2:toggled"
  )

  private def regular(p: Param): Seq[String] =
    val base = Seq(s"lv2:default ${num(p.default)}", s"lv2:minimum ${num(p.min)}", s"lv2:maximum ${num(p.max)}")
    val props = Seq.newBuilder[String]
    p match
      case f: FloatParam if f.mapping == Mapping.Logarithmic => props += "pprops:logarithmic"
      case _: IntParam                                       => props += "lv2:integer"
      case _: BoolParam                                      => props += "lv2:toggled"
      case _: ChoiceParam                                    => props ++= Seq("lv2:integer", "lv2:enumeration")
      case _                                                 => ()
    if !p.automatable then props += "pprops:expensive"
    val propLine = props.result()
    val scale = p match
      case c: ChoiceParam =>
        Seq(c.choices.zipWithIndex.map((label, i) => s"[ rdfs:label ${str(label)} ; rdf:value $i ]").mkString("lv2:scalePoint ", " , ", ""))
      case _ => Nil
    base ++ (if propLine.isEmpty then Nil else Seq(s"lv2:portProperty ${propLine.mkString(", ")}")) ++ unit(p.unit) ++ scale

  private def unit(u: String): Seq[String] = u.toLowerCase match
    case ""            => Nil
    case "db"          => Seq("units:unit units:db")
    case "hz"          => Seq("units:unit units:hz")
    case "khz"         => Seq("units:unit units:khz")
    case "ms"          => Seq("units:unit units:ms")
    case "s" | "sec"   => Seq("units:unit units:s")
    case "%"           => Seq("units:unit units:pc")
    case "bpm"         => Seq("units:unit units:bpm")
    case "cents"       => Seq("units:unit units:cent")
    case "semitones"   => Seq("units:unit units:semitone12TET")
    case "st"          => Seq("units:unit units:semitone12TET")
    case "samples"     => Seq("units:unit units:frame")
    case "deg" | "°"   => Seq("units:unit units:degree")
    case _ =>
      Seq(s"units:unit [ a units:Unit ; rdfs:label ${str(u)} ; units:symbol ${str(u)} ; units:render ${str("%f " + u)} ]")

  private def num(d: Double): String = if d == math.rint(d) && math.abs(d) < 1e15 then f"$d%.1f" else d.toString

  private def str(s: String): String =
    "\"" + s.flatMap {
      case '"'  => "\\\""
      case '\\' => "\\\\"
      case '\n' => "\\n"
      case '\r' => "\\r"
      case c    => c.toString
    } + "\""
