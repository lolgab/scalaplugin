import scala.scalanative.unsafe.*
import scalaplugin.*
import scalaplugin.dsp.{Db, LinearSmoother}

final class Gain extends AudioPlugin:
  val gain = param(FloatParam("gain", "Gain", -60, 12, 0, unit = "dB", decimals = 1))
  val invert = param(BoolParam("invert", "Invert phase", false))
  val bypass = param(BoolParam.bypass())

  private val smoother = LinearSmoother(rampMs = 20)

  private def targetGain: Double = Db.toGain(gain.value) * (if invert.bool then -1 else 1)

  override def prepare(sampleRate: Double, maxBlockSize: Int): Unit =
    smoother.prepare(sampleRate)
    smoother.reset(targetGain)

  def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
    smoother.target = targetGain
    buffer.copyInputsToOutputs()
    for i <- buffer.indices do
      val g = smoother.next().toFloat
      for ch <- buffer.outChannels do buffer.out(ch)(i) *= g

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
