package scalaplugin.lv2

import scalaplugin.*

class Lv2TurtleSuite extends munit.FunSuite:
  final class P extends AudioPlugin:
    val freq = param(FloatParam("freq", "Freq", 20, 20000, 1000, unit = "Hz", mapping = Mapping.Logarithmic))
    val mode = param(ChoiceParam("mode", "Mode", IndexedSeq("A \"quoted\"", "B")))
    val on = param(BoolParam("on", "On", true))
    def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit = ()

  val d = PluginDescriptor(
    PluginInfo("com.example.p", "P", "Ex", buses = BusLayout.stereoWithSidechain, midiInput = true)
  )(P())

  test("port layout"):
    val ports = Lv2Ports(d.info, d.params)
    assertEquals(ports.audioInCount, 4)
    assertEquals(ports.audioOutCount, 2)
    assertEquals(ports.controlIn, 6)
    assertEquals(ports.latency, 9)
    assertEquals(ports.eventsIn, 10)
    assertEquals(ports.audioPorts.map(_._1), IndexedSeq("in_0_0", "in_0_1", "in_1_0", "in_1_1", "out_0_0", "out_0_1"))

  test("turtle describes ports and properties"):
    val ttl = Lv2Turtle.describe(d)
    assert(ttl.contains("<urn:scalaplugin:com.example.p>"))
    assert(ttl.contains("lv2:symbol \"freq\""))
    assert(ttl.contains("pprops:logarithmic"))
    assert(ttl.contains("units:unit units:hz"))
    assert(ttl.contains("lv2:portProperty lv2:integer, lv2:enumeration"))
    assert(ttl.contains("rdfs:label \"A \\\"quoted\\\"\""))
    assert(ttl.contains("lv2:toggled"))
    assert(ttl.contains("atom:supports midi:MidiEvent, time:Position"))
    assert(ttl.contains("lv2:index 10"))
    assert(!ttl.contains("lv2:index 11"))
    // only the side chain's two ports and the events port are optional
    assertEquals(ttl.split("lv2:connectionOptional", -1).length - 1, 3)

  test("manifest points at the binary"):
    val m = Lv2Turtle.manifest(Seq(d), "p.so")
    assert(m.contains("lv2:binary <p.so>"))
    assert(m.contains("rdfs:seeAlso <plugins.ttl>"))

  test("the bypass parameter is an lv2:enabled port"):
    final class B extends AudioPlugin:
      val bypass = param(BoolParam.bypass())
      def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit = ()
    val ttl = Lv2Turtle.describe(PluginDescriptor(PluginInfo("com.example.b", "B", "Ex"))(B()))
    assert(ttl.contains("lv2:designation lv2:enabled"))
    assert(ttl.contains("lv2:name \"Enabled\""))
    assert(ttl.contains("lv2:default 1.0"))

  test("presets become pset:Presets listed in the manifest"):
    final class WithPresets extends AudioPlugin:
      val freq = param(FloatParam("freq", "Freq", 20, 20000, 1000))
      val bypass = param(BoolParam.bypass())
      override def presets = IndexedSeq(Preset("Low End", "freq" -> 100), Preset("Off", "bypass" -> 1), Preset("Low End"))
      def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit = ()
    val pd = PluginDescriptor(PluginInfo("com.example.wp", "WP", "Ex"))(WithPresets())
    val uris = Lv2Turtle.presetUris(pd)
    assertEquals(uris.map(_.dropWhile(_ != '#')), IndexedSeq("#preset-low-end-0", "#preset-off", "#preset-low-end-2"))
    val ttl = Lv2Turtle.presets(pd)
    assert(ttl.contains("rdfs:label \"Low End\" ;\n    lv2:port [ lv2:symbol \"freq\" ; pset:value 100.0 ]"))
    assert(ttl.contains("[ lv2:symbol \"bypass\" ; pset:value 0.0 ]"), ttl)
    val m = Lv2Turtle.manifest(Seq(pd), "wp.so")
    assertEquals(uris.count(u => m.contains(s"<$u>\n    a pset:Preset")), 3)
