import scala.scalanative.unsafe.*
import scalaplugin.*
import scalaplugin.dsp.{Db, LinearSmoother}

final class Gain extends AudioPlugin:
  val gain = param(FloatParam("gain", "Gain", -60, 12, 0, unit = "dB", decimals = 1))
  val invert = param(BoolParam("invert", "Invert phase", false))

  private val smoother = LinearSmoother(rampMs = 20)

  override def prepare(sampleRate: Double, maxBlockSize: Int): Unit =
    smoother.prepare(sampleRate)
    smoother.reset(target)

  private def target: Double = Db.toGain(gain.value) * (if invert.bool then -1 else 1)

  def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
    smoother.setTarget(target)
    val channels = math.min(buffer.mainInputChannels, buffer.mainOutputChannels)
    var i = 0
    while i < buffer.frames do
      val g = smoother.next().toFloat
      var ch = 0
      while ch < channels do
        buffer.out(ch)(i) = buffer.in(ch)(i) * g
        ch += 1
      i += 1

object Gain:
  val descriptor: PluginDescriptor = PluginDescriptor(
    PluginInfo(
      id = "io.github.scalaplugin.gain",
      name = "Scala Gain",
      vendor = "scalaplugin",
      version = "0.1.0",
      url = "https://github.com/lolgab/scalaplugin",
      subcategory = Subcategory.Utility
    )
  )(Gain())

object Plugins extends PluginLibrary(Gain.descriptor):
  @exported("scalaplugin_init") def init(): Unit = install()
  def main(args: Array[String]): Unit = cli(args)
