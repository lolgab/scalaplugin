package scalaplugin.dsp

class DspSuite extends munit.FunSuite:
  val sr = 48000.0

  /** Steady-state gain of `f` for a sine at `hz`. */
  def gainAt(hz: Double)(f: Double => Double): Double =
    val n = 48000
    var peak = 0.0
    for i <- 0 until n do
      val y = f(math.sin(2 * math.Pi * hz * i / sr))
      if i > n / 2 then peak = math.max(peak, math.abs(y))
    peak

  test("biquad low-pass passes lows and cuts highs"):
    val b = Biquad()
    b.set(FilterType.LowPass, sr, 1000)
    assertEqualsDouble(b.magnitude(1000, sr), 0.7071, 1e-3)
    assertEqualsDouble(gainAt(100)(b.process), 1.0, 0.01)
    b.reset()
    assert(gainAt(10000)(b.process) < 0.02)

  test("biquad peak and shelves reach their gain"):
    val b = Biquad()
    b.set(FilterType.Peak, sr, 2000, q = 1, gainDb = 6)
    assertEqualsDouble(Db.fromGain(b.magnitude(2000, sr)), 6.0, 1e-6)
    b.set(FilterType.LowShelf, sr, 200, gainDb = -12)
    assertEqualsDouble(Db.fromGain(b.magnitude(10, sr)), -12.0, 0.1)
    b.set(FilterType.HighShelf, sr, 2000, gainDb = 9)
    assertEqualsDouble(Db.fromGain(b.magnitude(20000, sr)), 9.0, 0.1)

  test("svf matches the biquad's responses"):
    for tpe <- Seq(FilterType.LowPass, FilterType.HighPass, FilterType.Peak, FilterType.Notch) do
      val s = Svf()
      s.set(tpe, sr, 1000, q = 0.8, gainDb = 6)
      val b = Biquad()
      b.set(tpe, sr, 1000, q = 0.8, gainDb = 6)
      for hz <- Seq(100.0, 3000.0) do
        s.reset()
        assertEqualsDouble(gainAt(hz)(s.process), b.magnitude(hz, sr), 0.01, s"$tpe at $hz Hz")

  test("delay line reads whole and fractional delays"):
    val d = DelayLine()
    d.prepare(100)
    for i <- 1 to 10 do d.push(i.toFloat)
    assertEquals(d.read(0), 10f)
    assertEquals(d.read(3), 7f)
    assertEqualsFloat(d.read(2.5), 7.5f, 1e-6f)
    assertEquals(d.read(50), 0f)

  test("adsr goes through its stages"):
    val env = Adsr()
    env.prepare(1000)
    env.set(attackMs = 10, decayMs = 100, sustain = 0.5, releaseMs = 100)
    env.noteOn()
    for _ <- 0 until 10 do env.next()
    assertEqualsDouble(env.value, 1.0, 1e-9)
    for _ <- 0 until 200 do env.next()
    assertEquals(env.stage, AdsrStage.Sustain)
    assertEqualsDouble(env.value, 0.5, 1e-9)
    env.noteOff()
    for _ <- 0 until 200 do env.next()
    assert(!env.isActive)

  test("oscillators stay in range and have the right period"):
    for w <- Waveform.values do
      val o = Oscillator()
      o.waveform = w
      o.setFrequency(1000, sr)
      val xs = Array.fill(4800)(o.next())
      assert(xs.forall(x => math.abs(x) <= 1.2), s"$w out of range: ${xs.map(math.abs).max}")
      // zero crossings upwards: 100 cycles
      val ups = (1 until xs.length).count(i => xs(i - 1) < 0 && xs(i) >= 0)
      assert(math.abs(ups - 100) <= 1, s"$w: $ups cycles")

  test("smoothers reach their target"):
    val l = LinearSmoother(rampMs = 1)
    l.prepare(sr)
    l.target = 2
    for _ <- 0 until 48 do l.next()
    assertEqualsDouble(l.value, 2.0, 1e-9)
    val e = ExpSmoother(timeMs = 1)
    e.prepare(sr)
    e.target = 1
    for _ <- 0 until 48 do e.next()
    assertEqualsDouble(e.value, 1 - math.exp(-1), 1e-3)

  test("pitch conversions"):
    assertEqualsDouble(Pitch.noteToHz(69), 440.0, 1e-9)
    assertEqualsDouble(Pitch.noteToHz(81), 880.0, 1e-9)
    assertEqualsDouble(Pitch.hzToNote(261.6255653), 60.0, 1e-6)
