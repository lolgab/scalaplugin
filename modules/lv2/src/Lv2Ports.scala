package scalaplugin.lv2

import scalaplugin.*

/** The LV2 port layout of a plugin, shared by the runtime and the Turtle generator:
  *
  *   1. audio inputs, bus by bus, channel by channel
  *   1. audio outputs, the same way
  *   1. one control input per parameter, in declaration order
  *   1. `latency`: control output (lv2:reportsLatency)
  *   1. `events_in`: atom sequence input (MIDI if the plugin takes it, and time:Position)
  */
final class Lv2Ports(val info: PluginInfo, val params: IndexedSeq[Param]):
  val audioIn: Int = 0
  val audioInCount: Int = info.buses.totalInputChannels
  val audioOut: Int = audioIn + audioInCount
  val audioOutCount: Int = info.buses.totalOutputChannels
  val controlIn: Int = audioOut + audioOutCount
  val latency: Int = controlIn + params.size
  val eventsIn: Int = latency + 1
  val count: Int = eventsIn + 1

  /** (symbol, name) of each audio port, inputs then outputs. */
  def audioPorts: IndexedSeq[(String, String, Boolean)] =
    def ports(buses: Seq[Bus], dir: String, input: Boolean) =
      for
        (bus, b) <- buses.zipWithIndex.toIndexedSeq
        ch <- 0 until bus.channels
      yield
        val sym = s"${dir}_${b}_$ch"
        val suffix =
          if bus.channels == 1 then ""
          else if bus.channels == 2 then (if ch == 0 then " L" else " R")
          else s" ${ch + 1}"
        (sym, s"${bus.name}$suffix", input)
    ports(info.buses.inputs, "in", true) ++ ports(info.buses.outputs, "out", false)

  /** Whether each audio port belongs to an optional bus, in [[audioPorts]] order. */
  def audioPortOptional: IndexedSeq[Boolean] =
    (info.buses.inputs ++ info.buses.outputs).toIndexedSeq.flatMap(b => IndexedSeq.fill(b.channels)(b.optional))
