import scala.scalanative.unsafe.*
import scalaplugin.*
import scalaplugin.dsp.*

/** One voice: a band-limited oscillator through an envelope. */
final class Voice:
  val osc = Oscillator()
  val env = Adsr()
  var key = -1
  var velocity = 0.0
  var startedAt = 0L

  def isFree: Boolean = !env.isActive

  def start(note: Int, vel: Double, now: Long): Unit =
    key = note; velocity = vel; startedAt = now
    if isFree then osc.reset()
    env.noteOn()

  def stop(): Unit = env.noteOff()

/** A small polyphonic synthesizer: note events, voice allocation, pitch bend and the DSP library, without allocating
  * on the audio thread.
  */
final class Synth extends AudioPlugin:
  val waveform = param(ChoiceParam("wave", "Waveform", Waveform.values.map(_.toString).toIndexedSeq, defaultIndex = 1))
  val cutoff = param(FloatParam("cutoff", "Cutoff", 40, 18000, 4000, unit = "Hz", mapping = Mapping.Logarithmic, decimals = 0))
  val resonance = param(FloatParam("resonance", "Resonance", 0.5, 10, 0.7, decimals = 2))
  val attack = param(FloatParam("attack", "Attack", 1, 2000, 5, unit = "ms", mapping = Mapping.Logarithmic, decimals = 0))
  val decay = param(FloatParam("decay", "Decay", 1, 5000, 300, unit = "ms", mapping = Mapping.Logarithmic, decimals = 0))
  val sustain = param(FloatParam("sustain", "Sustain", 0, 100, 70, unit = "%", decimals = 0))
  val release = param(FloatParam("release", "Release", 1, 5000, 200, unit = "ms", mapping = Mapping.Logarithmic, decimals = 0))
  val volume = param(FloatParam("volume", "Volume", -60, 0, -12, unit = "dB", decimals = 1))

  override def presets: IndexedSeq[Preset] = IndexedSeq(
    Preset("Init"),
    Preset("Pluck", "wave" -> 1, "cutoff" -> 2500, "attack" -> 1, "decay" -> 250, "sustain" -> 0, "release" -> 150),
    Preset("Pad", "wave" -> 3, "cutoff" -> 1200, "attack" -> 600, "decay" -> 1000, "sustain" -> 80, "release" -> 2000),
    Preset("Square bass", "wave" -> 2, "cutoff" -> 600, "resonance" -> 3, "attack" -> 2, "sustain" -> 90, "release" -> 60)
  )

  private val voices = Array.fill(16)(Voice())
  private val filter = Svf()
  private var sampleRate = 44100.0
  private var clock = 0L
  private var bend = 0.0 // -1..1, two semitones each way

  override def prepare(sampleRate: Double, maxBlockSize: Int): Unit =
    this.sampleRate = sampleRate
    for v <- voices do v.env.prepare(sampleRate)

  override def reset(): Unit =
    for v <- voices do v.env.reset()
    filter.reset()
    bend = 0

  private def noteOn(key: Int, velocity: Float): Unit =
    // the voice already playing this key, else a free one, else the oldest
    val voice = voices.findOrElse(v => v.key == key && !v.isFree) {
      voices.findOrElse(_.isFree)(voices.minBy(_.startedAt.toDouble))
    }
    clock += 1
    voice.start(key, velocity, clock)
    voice.osc.setFrequency(Pitch.noteToHz(key + bend * 2), sampleRate)

  private def noteOff(key: Int): Unit = for v <- voices do if v.key == key then v.stop()

  private def handle(e: Event): Unit =
    e.kind match
      case EventKind.NoteOn    => noteOn(e.key, e.value)
      case EventKind.NoteOff   => noteOff(e.key)
      case EventKind.PitchBend =>
        bend = e.value
        for v <- voices do if !v.isFree then v.osc.setFrequency(Pitch.noteToHz(v.key + bend * 2), sampleRate)
      case _ => ()

  def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
    val gain = Db.toGain(volume.value)
    val wave = Waveform.fromOrdinal(waveform.selected)
    filter.set(FilterType.LowPass, sampleRate, cutoff.value, resonance.value)
    for v <- voices do
      v.osc.waveform = wave
      v.env.set(attack.value, decay.value, sustain.value / 100, release.value)

    buffer.clearOutputs()
    var next = 0 // the next event to apply
    for i <- buffer.indices do
      while next < events.size && events(next).time <= i do
        handle(events(next))
        next += 1
      var s = 0.0
      for v <- voices do
        if !v.isFree then s += v.osc.next() * v.env.next() * v.velocity
      val out = (filter.process(s) * gain).toFloat
      for ch <- buffer.outChannels do buffer.out(ch)(i) = out

  override def tailSamples: Int = (release.value * sampleRate / 1000).toInt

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
