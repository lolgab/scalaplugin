import scala.scalanative.unsafe.*
import scalaplugin.*
import scalaplugin.dsp.Db

/** A small polyphonic synthesizer: shows note events, voice allocation and allocation-free processing. */
final class Synth extends AudioPlugin:
  val waveform = param(ChoiceParam("wave", "Waveform", IndexedSeq("Sine", "Saw", "Square")))
  val attack = param(FloatParam("attack", "Attack", 1, 2000, 5, unit = "ms", mapping = Mapping.Logarithmic, decimals = 0))
  val release = param(FloatParam("release", "Release", 1, 5000, 200, unit = "ms", mapping = Mapping.Logarithmic, decimals = 0))
  val volume = param(FloatParam("volume", "Volume", -60, 0, -12, unit = "dB", decimals = 1))

  private final val Voices = 16
  private val key = Array.fill(Voices)(-1)
  private val phase = new Array[Double](Voices)
  private val freq = new Array[Double](Voices)
  private val env = new Array[Double](Voices)
  private val velocity = new Array[Double](Voices)
  private val held = new Array[Boolean](Voices)
  private val age = new Array[Long](Voices)
  private var clock = 0L
  private var sampleRate = 44100.0

  override def prepare(sampleRate: Double, maxBlockSize: Int): Unit = this.sampleRate = sampleRate
  override def reset(): Unit = java.util.Arrays.fill(key, -1)

  private def noteOn(k: Int, vel: Float): Unit =
    // a free voice, else the oldest
    var v = 0
    var best = -1
    while v < Voices do
      if key(v) < 0 && best < 0 then best = v
      v += 1
    if best < 0 then
      best = 0
      v = 1
      while v < Voices do
        if age(v) < age(best) then best = v
        v += 1
    key(best) = k; held(best) = true; velocity(best) = vel; env(best) = 0; phase(best) = 0
    freq(best) = 440.0 * math.pow(2, (k - 69) / 12.0)
    clock += 1; age(best) = clock

  private def noteOff(k: Int): Unit =
    var v = 0
    while v < Voices do
      if key(v) == k then held(v) = false
      v += 1

  def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
    buffer.clearOutputs()
    val gain = Db.toGain(volume.value)
    val up = 1.0 / math.max(1.0, attack.value * sampleRate / 1000)
    val down = math.exp(-1.0 / math.max(1.0, release.value * sampleRate / 1000))
    val wave = waveform.selected
    val left = buffer.out(0)
    val right = if buffer.mainOutputChannels > 1 then buffer.out(1) else null
    var e = 0
    var i = 0
    while i < buffer.frames do
      while e < events.size && events.time(e) <= i do
        events.kind(e) match
          case EventKind.NoteOn  => noteOn(events.key(e), events.value(e))
          case EventKind.NoteOff => noteOff(events.key(e))
          case _                 => ()
        e += 1
      var s = 0.0
      var v = 0
      while v < Voices do
        if key(v) >= 0 then
          env(v) = if held(v) then math.min(1.0, env(v) + up) else env(v) * down
          if !held(v) && env(v) < 1e-4 then key(v) = -1
          else
            val p = phase(v)
            val osc = wave match
              case 0 => math.sin(2 * math.Pi * p)
              case 1 => 2 * p - 1
              case _ => if p < 0.5 then 1.0 else -1.0
            s += osc * env(v) * velocity(v)
            phase(v) = (p + freq(v) / sampleRate) % 1.0
        v += 1
      val out = (s * gain).toFloat
      left(i) = out
      if right != null then right(i) = out
      i += 1

  override def tailSamples: Int = (release.value * sampleRate / 1000 * 10).toInt

object Synth:
  val descriptor: PluginDescriptor = PluginDescriptor(
    PluginInfo(
      id = "io.github.scalaplugin.synth",
      name = "Scala Synth",
      vendor = "scalaplugin",
      version = "0.1.0",
      url = "https://github.com/lolgab/scalaplugin",
      category = Category.Instrument,
      subcategory = Subcategory.Synth,
      buses = BusLayout.StereoInstrument,
      midiInput = true
    )
  )(Synth())

object Plugins extends PluginLibrary(Synth.descriptor):
  @exported("scalaplugin_init") def init(): Unit = install()
  def main(args: Array[String]): Unit = cli(args)
