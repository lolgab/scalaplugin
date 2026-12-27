package scalaplugin

import java.io.{DataInputStream, DataOutputStream}
import scala.collection.mutable.ArrayBuffer

/** Base class of a plugin. One instance per plugin instance in the host.
  *
  * Declare parameters as fields with [[param]]; their declaration order is the order hosts show. Constructing an
  * instance must be cheap and free of side effects: the framework also builds throwaway instances to read the parameter
  * list (metadata generation, LV2 UIs).
  *
  * Threads: [[process]] runs on the host's audio thread and must not block, lock, do I/O or allocate (allocation can
  * trigger a garbage collection, which pauses the audio thread). Prepare everything in [[prepare]]. The other methods
  * run on the host's main or UI thread.
  *
  * {{{
  * final class Gain extends AudioPlugin:
  *   val gain = param(FloatParam("gain", "Gain", -60, 12, 0, unit = "dB"))
  *   def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
  *     val g = dsp.Db.toGain(gain.float)
  *     ...
  * }}}
  */
abstract class AudioPlugin:
  private val paramBuffer = ArrayBuffer.empty[Param]
  private var paramsClosed = false

  /** Registers a parameter of this instance. Call it from field initializers only. */
  protected final def param[P <: Param](p: P): P =
    if paramsClosed then throw IllegalStateException("parameters must be declared in the constructor")
    require(!paramBuffer.exists(_.id == p.id), s"duplicate parameter id '${p.id}'")
    require(
      !paramBuffer.exists(_.hashId == p.hashId) && !Param.isReservedHash(p.hashId),
      s"parameter id '${p.id}' collides with another id's hash, rename it"
    )
    require(!(p.isBypass && paramBuffer.exists(_.isBypass)), "a plugin has at most one bypass parameter")
    p.index = paramBuffer.size
    paramBuffer += p
    p

  /** Parameters in declaration order. */
  final lazy val params: IndexedSeq[Param] =
    paramsClosed = true
    paramBuffer.toIndexedSeq

  final def paramById(id: String): Option[Param] = params.find(_.id == id)

  /** The parameter made with [[BoolParam.bypass]], if any. Hosts map their bypass button to it. */
  final lazy val bypassParam: Option[BoolParam] = params.collectFirst { case b: BoolParam if b.isBypass => b }

  /** Whether the bypass parameter is on. */
  final def bypassed: Boolean = bypassParam.exists(_.bool)

  /** Factory presets, shown by hosts as VST3 programs and LV2 presets. Must not depend on the instance's state. */
  def presets: IndexedSeq[Preset] = IndexedSeq.empty

  // each preset as plain values by parameter index, NaN for "keep": applying one does not allocate
  private lazy val presetValues: IndexedSeq[Array[Double]] =
    presets.map { preset =>
      val unknown = preset.valuesById.keySet -- params.map(_.id)
      require(unknown.isEmpty, s"preset '${preset.name}' names unknown parameters: ${unknown.mkString(", ")}")
      params.map(p => preset.valuesById.get(p.id).fold(Double.NaN)(p.clamp)).toArray
    }

  @volatile private var _currentPreset = 0

  /** The index of the last preset applied. */
  final def currentPreset: Int = _currentPreset

  /** Reads [[presets]] into the form [[applyPreset]] uses, so that applying one later does not allocate. The format
    * wrappers call it when they create the instance.
    */
  private[scalaplugin] final def preparePresets(): Unit = presetValues: Unit

  /** Sets the parameters a preset names. Allocation free on the audio thread. */
  final def applyPreset(index: Int): Unit =
    val values = presetValues
    if index >= 0 && index < values.size then
      val v = values(index)
      for i <- Indices(v.length) do if !v(i).isNaN then params(i).value = v(i)
      _currentPreset = index

  private var _host: PluginHost = PluginHost.None

  /** The host, as seen by this instance. Set by the format wrapper before [[prepare]]. */
  final def host: PluginHost = _host
  private[scalaplugin] final def host_=(h: PluginHost): Unit = _host = h

  /** Called before processing starts and whenever the sample rate or maximum block size change. Allocate buffers here. */
  def prepare(sampleRate: Double, maxBlockSize: Int): Unit = ()

  /** Processes one block. See the class documentation for the rules of the audio thread. */
  def process(buffer: AudioBuffer, events: Events, transport: Transport): Unit

  /** Processes one block while [[bypassed]]: by default copies the main inputs to the main outputs (an instrument
    * outputs silence). Override it to keep latency compensation or to fade out tails.
    */
  def processBypassed(buffer: AudioBuffer, events: Events, transport: Transport): Unit =
    buffer.copyInputsToOutputs()
    for bus <- Indices(buffer.outputBuses) do if bus > 0 then buffer.clearOutput(bus)

  /** Clears internal state (delay lines, envelopes), e.g. when the transport jumps or the plugin is re-activated. */
  def reset(): Unit = ()

  /** Called when processing stops. */
  def releaseResources(): Unit = ()

  /** Latency in samples. Call [[PluginHost.latencyChanged]] when it changes. */
  def latencySamples: Int = 0

  /** How long the plugin keeps producing sound after its input stops, in samples; `Int.MaxValue` means forever. */
  def tailSamples: Int = 0

  /** Saves state that is not in the parameters. Parameters are saved by the framework. */
  def saveExtraState(out: DataOutputStream): Unit = ()

  /** Loads what [[saveExtraState]] wrote. `version` is the value of [[stateVersion]] when the state was saved. */
  def loadExtraState(in: DataInputStream, version: Int): Unit = ()

  def stateVersion: Int = 1

  /** The GUI, or None for a plugin without one (hosts then show a generic editor). Called on the UI thread each time the
    * host opens the editor.
    */
  def createEditor(): Option[Editor] = None

/** What the plugin can ask of the host. Implemented by the format wrappers; safe to call from the UI thread. */
trait PluginHost:
  def name: String

  /** Gesture start, e.g. mouse down on a knob. Must be paired with [[endEdit]]. */
  def beginEdit(p: Param): Unit

  /** Sets the parameter and tells the host (for automation recording and for the audio thread). */
  def performEdit(p: Param, plain: Double): Unit
  def endEdit(p: Param): Unit

  /** Sets a parameter in one gesture. */
  final def setParam(p: Param, plain: Double): Unit =
    beginEdit(p)
    performEdit(p, plain)
    endEdit(p)

  def latencyChanged(): Unit

  /** Asks the host to resize the editor. Returns false if it refused. */
  def requestEditorResize(width: Int, height: Int): Boolean

object PluginHost:
  /** Before the wrapper attaches a host, and in tests: edits change the parameter only. */
  object None extends PluginHost:
    def name: String = "none"
    def beginEdit(p: Param): Unit = ()
    def performEdit(p: Param, plain: Double): Unit = p.value = plain
    def endEdit(p: Param): Unit = ()
    def latencyChanged(): Unit = ()
    def requestEditorResize(width: Int, height: Int): Boolean = false

/** A plugin class: its static description and how to make instances. */
final class PluginDescriptor(val info: PluginInfo, factory: () => AudioPlugin):
  def create(): AudioPlugin = factory()

  /** An instance used only to read the parameter list. */
  lazy val prototype: AudioPlugin = factory()
  def params: IndexedSeq[Param] = prototype.params

object PluginDescriptor:
  def apply(info: PluginInfo)(factory: => AudioPlugin): PluginDescriptor = new PluginDescriptor(info, () => factory)
