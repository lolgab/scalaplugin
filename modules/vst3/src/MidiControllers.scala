package scalaplugin.vst3

import scalaplugin.{EventKind, Events, Param}

/** VST3 has no MIDI controller events: hosts turn controllers into parameter changes of the parameters that
  * `IMidiMapping` names. Like JUCE, a plugin that takes MIDI gets one hidden parameter per channel and controller (CC
  * 0-127, channel pressure, pitch bend), whose changes become [[Events]] again.
  */
private[vst3] object MidiControllers:
  final val Channels = 16
  final val PerChannel = 130 // CC 0-127, kAfterTouch = 128, kPitchBend = 129
  final val AfterTouch = 128
  final val PitchBend = 129
  final val Count = Channels * PerChannel

  inline def id(index: Int): Int = Param.ReservedHashBase + index
  inline def index(channel: Int, controller: Int): Int = channel * PerChannel + controller

  def default(index: Int): Double = if index % PerChannel == PitchBend then 0.5 else 0.0

  def title(index: Int): String =
    val ch = index / PerChannel + 1
    index % PerChannel match
      case AfterTouch => s"Channel Pressure ($ch)"
      case PitchBend  => s"Pitch Bend ($ch)"
      case cc         => s"MIDI CC $cc ($ch)"

  def format(index: Int, normalized: Double): String =
    if index % PerChannel == PitchBend then f"${normalized * 2 - 1}%.3f" else math.round(normalized * 127).toString

  def parse(index: Int, text: String): Option[Double] =
    text.trim.toDoubleOption.map { v =>
      if index % PerChannel == PitchBend then (v + 1) / 2 else v / 127
    }.map(n => math.min(1.0, math.max(0.0, n)))

  /** Adds the event a controller change at sample `time` stands for. */
  def addEvent(events: Events, index: Int, time: Int, normalized: Double): Unit =
    val ch = index / PerChannel
    val n = normalized.toFloat
    index % PerChannel match
      case AfterTouch => events.add(EventKind.ChannelPressure, time, ch, 0, n)
      case PitchBend  => events.add(EventKind.PitchBend, time, ch, 0, n * 2 - 1)
      case cc         => events.add(EventKind.ControlChange, time, ch, cc, n)
