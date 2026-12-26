package scalaplugin

/** The host's transport for the current block. Fields the host did not provide keep their `has*` flag false. Updated in
  * place by the format wrappers before each `process` call.
  */
final class Transport:
  var sampleRate: Double = 44100
  var playing: Boolean = false
  var recording: Boolean = false
  var looping: Boolean = false

  var hasTempo: Boolean = false
  var tempo: Double = 120

  var hasTimeSignature: Boolean = false
  var timeSigNumerator: Int = 4
  var timeSigDenominator: Int = 4

  /** Position of the first sample of the block, in samples from the song start. */
  var hasSamplePosition: Boolean = false
  var samplePosition: Long = 0

  /** Position of the first sample of the block, in quarter notes from the song start. */
  var hasPpqPosition: Boolean = false
  var ppqPosition: Double = 0

  var hasBarStart: Boolean = false
  var barStartPpq: Double = 0

  var hasLoop: Boolean = false
  var loopStartPpq: Double = 0
  var loopEndPpq: Double = 0

  private[scalaplugin] def reset(): Unit =
    playing = false; recording = false; looping = false
    hasTempo = false; hasTimeSignature = false; hasSamplePosition = false
    hasPpqPosition = false; hasBarStart = false; hasLoop = false
