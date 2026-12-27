package scalaplugin

class CoreSuite extends munit.FunSuite:
  test("md5 matches known digests"):
    assertEquals(Md5.hex(""), "d41d8cd98f00b204e9800998ecf8427e")
    assertEquals(Md5.hex("The quick brown fox jumps over the lazy dog"), "9e107d9d372bb6826bd81d3542a419d6")
    assertEquals(Md5.hex("a" * 100), "36a92cc94a9e0fa21f625f8bfb007adf")

  test("float param mappings round trip"):
    val lin = FloatParam("lin", "Lin", -60, 12, 0)
    val log = FloatParam("freq", "Freq", 20, 20000, 1000, mapping = Mapping.Logarithmic)
    val skew = FloatParam("skew", "Skew", 0, 100, 10, mapping = Mapping.Skewed(0.3))
    for p <- Seq(lin, log, skew); n <- Seq(0.0, 0.1, 0.5, 0.77, 1.0) do
      assertEqualsDouble(p.toNormalized(p.fromNormalized(n)), n, 1e-9)
    assertEqualsDouble(log.fromNormalized(0.5), math.sqrt(20.0 * 20000), 1e-6)
    assertEqualsDouble(lin.toNormalized(1000), 1.0, 0)

  test("stepped params"):
    val i = IntParam("steps", "Steps", 1, 4, 2)
    assertEquals((0 to 10).map(k => i.fromNormalized(k / 10.0).toInt), IndexedSeq(1, 1, 1, 2, 2, 3, 3, 3, 4, 4, 4))
    assertEqualsDouble(i.toNormalized(3), 2.0 / 3, 1e-12)
    val c = ChoiceParam("mode", "Mode", IndexedSeq("A", "B", "C"))
    assertEquals(c.format(c.fromNormalized(1.0)), "C")
    assertEquals(c.parse("b"), Some(1.0))
    val b = BoolParam("on", "On", true)
    assertEquals(b.bool, true)

  test("param ids are validated"):
    intercept[IllegalArgumentException](FloatParam("9x", "x", 0, 1, 0))
    intercept[IllegalArgumentException](FloatParam("a b", "x", 0, 1, 0))

  class Two extends AudioPlugin:
    val a = param(FloatParam("a", "A", 0, 10, 1))
    val b = param(BoolParam("b", "B", false))
    var extra = 0
    override def saveExtraState(out: java.io.DataOutputStream): Unit = out.writeInt(extra)
    override def loadExtraState(in: java.io.DataInputStream, version: Int): Unit = extra = in.readInt()
    def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit = ()

  test("state round trip"):
    val p = Two()
    p.a.value = 7.5; p.b.value = 1; p.extra = 42
    val q = Two()
    assert(State.load(q, State.save(p)))
    assertEqualsDouble(q.a.value, 7.5, 0)
    assert(q.b.bool)
    assertEquals(q.extra, 42)
    assert(!State.load(q, Array[Byte](1, 2, 3)))

  test("events stay sorted"):
    val e = Events(8)
    e.noteOn(10, 0, 60, 1f)
    e.noteOn(2, 0, 61, 1f)
    e.addMidi(5, 0xe0, 0, 64)
    assertEquals((0 until e.size).map(e(_).time), IndexedSeq(2, 5, 10))
    assertEquals(e(1).kind, EventKind.PitchBend)
    assertEqualsFloat(e(1).value, 0f, 1e-6f)
    var keys = List.empty[Int]
    for ev <- e do keys ::= ev.key
    assertEquals(keys.reverse, List(61, 0, 60))
    var between = 0
    e.foreachBetween(3, 11)(_ => between += 1)
    assertEquals(between, 2)
    for _ <- 0 until 10 do e.noteOn(1, 0, 1, 1)
    assertEquals(e.size, 8)
    assert(e.dropped > 0)

  test("param hash is 31 bits and stable"):
    assertEquals(Param.hash("gain"), Param.hash("gain"))
    assert(Param.hash("gain") >= 0)

  test("bypass parameter"):
    class Byp extends AudioPlugin:
      val bypass = param(BoolParam.bypass())
      def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit = ()
    val p = Byp()
    assertEquals(p.bypassParam, Some(p.bypass))
    assert(!p.bypassed)
    p.bypass.value = 1
    assert(p.bypassed)
    class Two extends AudioPlugin:
      val a = param(BoolParam.bypass("a"))
      val b = param(BoolParam.bypass("b"))
      def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit = ()
    intercept[IllegalArgumentException](Two())

  test("indices and optional values"):
    var sum = 0
    for i <- Indices(5) do sum += i
    assertEquals(sum, 10)
    assertEquals(Indices(-3).size, 0)
    assert(Indices(4).forall(_ < 4))
    assertEquals(Indices(10).indexWhere(_ * 2 > 7), 4)
    assertEquals(Indices(4).foldLeft(1)(_ * 2 + _), 27)
    val t = OptDouble(120)
    assertEquals(t.getOrElse(0), 120.0)
    assertEquals(OptDouble.empty.getOrElse(90), 90.0)
    assertEquals(OptDouble.empty.toOption, None)
    assertEquals(OptLong(7).map(_ + 1).toOption, Some(8L))
    assert(OptLong.empty.isEmpty)

  test("transport keeps time signature and loop objects while they do not change"):
    val t = Transport()
    assertEquals(t.tempo.toOption, None)
    t.setTimeSignature(6, 8)
    val first = t.timeSignature
    t.setTimeSignature(6, 8)
    assert(t.timeSignature eq first)
    assertEquals(t.timeSignature, Some(TimeSignature(6, 8)))
    t.setTimeSignature(4, 4)
    assertEquals(t.timeSignature, Some(TimeSignature(4, 4)))

  test("array loops"):
    val a = Array(3, 1, 4, 1, 5)
    var s = 0
    for x <- a do s += x
    assertEquals(s, 14)
    assertEquals(a.count(_ == 1), 2)
    assertEquals(a.findOrElse(_ > 3)(-1), 4)
    assertEquals(a.findOrElse(_ > 9)(-1), -1)
    assertEquals(a.minBy(x => -x.toDouble), 5)
    assert(a.exists(_ == 5) && !a.forall(_ > 1))

  test("presets set the parameters they name"):
    class P extends AudioPlugin:
      val a = param(FloatParam("a", "A", 0, 10, 1))
      val b = param(IntParam("b", "B", 0, 4, 0))
      override def presets = IndexedSeq(Preset("one", "a" -> 5), Preset("two", "b" -> 3, "a" -> 99))
      def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit = ()
    val p = P()
    p.applyPreset(1)
    assertEquals((p.a.value, p.b.int, p.currentPreset), (10.0, 3, 1))
    p.applyPreset(0)
    assertEquals((p.a.value, p.b.int, p.currentPreset), (5.0, 3, 0))
    p.applyPreset(7)
    assertEquals(p.currentPreset, 0)
    class Bad extends AudioPlugin:
      override def presets = IndexedSeq(Preset("x", "nope" -> 1))
      def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit = ()
    intercept[IllegalArgumentException](Bad().preparePresets())
