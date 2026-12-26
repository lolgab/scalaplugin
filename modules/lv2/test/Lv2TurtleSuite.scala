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
    val m = Lv2Turtle.manifest(Seq(d.info), "p.so")
    assert(m.contains("lv2:binary <p.so>"))
    assert(m.contains("rdfs:seeAlso <plugins.ttl>"))
