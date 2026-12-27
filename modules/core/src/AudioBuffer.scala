package scalaplugin

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import scala.scalanative.libc.stdlib
import scala.scalanative.libc.string

/** The audio of one `process` call: pointers to the host's channel buffers, valid only during that call.
  *
  * Inputs and outputs may point to the same memory (in-place processing), so read an input sample before writing the
  * output sample at the same index, or use [[copyInputsToOutputs]] and process the outputs in place.
  *
  * Created once per instance by the format wrappers, with room for the plugin's bus layout; never allocates.
  */
final class AudioBuffer(val layout: BusLayout):
  private val inCount = layout.totalInputChannels
  private val outCount = layout.totalOutputChannels
  private val inPtrs: Ptr[Ptr[Float]] = alloc(math.max(1, inCount))
  private val outPtrs: Ptr[Ptr[Float]] = alloc(math.max(1, outCount))
  private val inOffsets = layout.inputs.scanLeft(0)(_ + _.channels).toArray
  private val outOffsets = layout.outputs.scanLeft(0)(_ + _.channels).toArray
  private val inActive = Array.fill(layout.inputs.size)(true)

  private var _frames = 0

  /** Number of samples in this block. */
  def frames: Int = _frames

  /** The sample indices of this block: `for i <- buffer.indices do ...` (no allocation, see [[Indices]]). */
  inline def indices: Indices = Indices(frames)

  /** The channel indices of the main input bus. */
  inline def inChannels: Indices = Indices(mainInputChannels)

  /** The channel indices of the main output bus. */
  inline def outChannels: Indices = Indices(mainOutputChannels)

  def inputBuses: Int = layout.inputs.size
  def outputBuses: Int = layout.outputs.size
  def inputChannels(bus: Int): Int = layout.inputs(bus).channels
  def outputChannels(bus: Int): Int = layout.outputs(bus).channels

  /** False when an optional input bus (a side chain) is not connected by the host; its channels then read as silence. */
  def inputConnected(bus: Int): Boolean = inActive(bus)

  /** Channel `ch` of input bus `bus`. */
  inline def input(bus: Int, ch: Int): Channel = Channel(inPtrs(inOffsets(bus) + ch))

  /** Channel `ch` of output bus `bus`. */
  inline def output(bus: Int, ch: Int): Channel = Channel(outPtrs(outOffsets(bus) + ch))

  /** Channel `ch` of the main input bus. */
  inline def in(ch: Int): Channel = Channel(inPtrs(ch))

  /** Channel `ch` of the main output bus. */
  inline def out(ch: Int): Channel = Channel(outPtrs(ch))

  def mainInputChannels: Int = layout.mainInputChannels
  def mainOutputChannels: Int = layout.mainOutputChannels

  /** Copies each main input channel to the main output channel with the same index (unless they are the same buffer),
    * and clears the outputs that have no input.
    */
  def copyInputsToOutputs(): Unit =
    for ch <- outChannels do
      val o = outPtrs(ch)
      if ch < mainInputChannels then
        val i = inPtrs(ch)
        if i != o then string.memmove(o.asInstanceOf[Ptr[Byte]], i.asInstanceOf[Ptr[Byte]], bytes(_frames))
      else clear(o)

  /** Clears the channels of output bus `bus`. */
  def clearOutput(bus: Int): Unit = for ch <- Indices(outputChannels(bus)) do clear(outPtrs(outOffsets(bus) + ch))

  /** Clears every output channel. */
  def clearOutputs(): Unit = for ch <- Indices(outCount) do clear(outPtrs(ch))

  private inline def bytes(frames: Int): CSize = (frames.toLong * 4).toCSize
  private def clear(p: Ptr[Float]): Unit = if p != null then string.memset(p.asInstanceOf[Ptr[Byte]], 0, bytes(_frames))

  // ---- for the format wrappers ----

  private[scalaplugin] def setFrames(n: Int): Unit = _frames = n
  private[scalaplugin] def setInput(flatIndex: Int, p: Ptr[Float]): Unit = inPtrs(flatIndex) = p
  private[scalaplugin] def setOutput(flatIndex: Int, p: Ptr[Float]): Unit = outPtrs(flatIndex) = p
  private[scalaplugin] def setInputConnected(bus: Int, connected: Boolean): Unit = inActive(bus) = connected
  private[scalaplugin] def inputOffset(bus: Int): Int = inOffsets(bus)
  private[scalaplugin] def outputOffset(bus: Int): Int = outOffsets(bus)
  private[scalaplugin] def totalInputs: Int = inCount
  private[scalaplugin] def totalOutputs: Int = outCount

  private def alloc(n: Int): Ptr[Ptr[Float]] =
    stdlib.calloc(n.toCSize, sizeof[Ptr[Float]]).asInstanceOf[Ptr[Ptr[Float]]]
