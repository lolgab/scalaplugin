package scalaplugin.vst3

import scala.scalanative.unsafe.*
import scala.scalanative.meta.LinktimeInfo
import scalaplugin.native.Mem

/** Constants, interface ids and struct offsets of the VST3 ABI (checked against SDK 3.8.1 headers). VST3 interfaces are
  * COM-style: an object starts with a pointer to a table of function pointers, the first three being `queryInterface`,
  * `addRef` and `release`; every method takes the object pointer first.
  */
object Vst3Abi:
  final val SdkVersion = "VST 3.8.1"

  // tresult
  final val kResultOk = 0
  final val kResultTrue = 0
  final val kResultFalse = 1
  val kNoInterface: Int = if LinktimeInfo.isWindows then 0x80004002 else -1
  val kInvalidArgument: Int = if LinktimeInfo.isWindows then 0x80070057 else 2
  val kNotImplemented: Int = if LinktimeInfo.isWindows then 0x80004001 else 3
  val kInternalError: Int = if LinktimeInfo.isWindows then 0x80004005 else 4

  // media types, directions, bus types and flags
  final val kAudio = 0
  final val kEvent = 1
  final val kInput = 0
  final val kOutput = 1
  final val kMain = 0
  final val kAux = 1
  final val kDefaultActive = 1
  final val kSample32 = 0

  // IComponentHandler::restartComponent flags
  final val kLatencyChanged = 8
  final val kParamValuesChanged = 4

  // ParameterInfo flags
  final val kCanAutomate = 1
  final val kIsReadOnly = 2
  final val kIsList = 8
  final val kIsHidden = 16
  final val kIsProgramChange = 1 << 15
  final val kIsBypass = 1 << 16

  // ProcessContext state flags
  final val kPlaying = 2
  final val kCycleActive = 4
  final val kRecording = 8
  final val kProjectTimeMusicValid = 512
  final val kTempoValid = 1024
  final val kBarPositionValid = 2048
  final val kCycleValid = 4096
  final val kTimeSigValid = 8192

  // Event types
  final val kNoteOnEvent = 0
  final val kNoteOffEvent = 1
  final val kDataEvent = 2
  final val kPolyPressureEvent = 3
  final val kLegacyMIDICCOutEvent = 65535

  // struct sizes and offsets
  object FactoryInfo:
    final val Size = 452; final val vendor = 0; final val url = 64; final val email = 320; final val flags = 448
    final val kUnicode = 16
  object ClassInfo:
    final val Size = 116; final val cid = 0; final val cardinality = 16; final val category = 20; final val name = 52
  object ClassInfo2:
    final val Size = 440; final val classFlags = 116; final val subCategories = 120; final val vendor = 248
    final val version = 312; final val sdkVersion = 376
  object ClassInfoW:
    final val Size = 696; final val cid = 0; final val cardinality = 16; final val category = 20; final val name = 52
    final val classFlags = 180; final val subCategories = 184; final val vendor = 312; final val version = 440
    final val sdkVersion = 568
  final val kManyInstances = 0x7fffffff
  object BusInfo:
    final val mediaType = 0; final val direction = 4; final val channelCount = 8; final val name = 12
    final val busType = 268; final val flags = 272
  object ProcessSetup:
    final val processMode = 0; final val symbolicSampleSize = 4; final val maxSamplesPerBlock = 8
    final val sampleRate = 16
  object AudioBusBuffers:
    final val Size = 24; final val numChannels = 0; final val silenceFlags = 8; final val channelBuffers32 = 16
  object ProcessData:
    final val symbolicSampleSize = 4; final val numSamples = 8; final val numInputs = 12; final val numOutputs = 16
    final val inputs = 24; final val outputs = 32; final val inputParameterChanges = 40
    final val outputParameterChanges = 48; final val inputEvents = 56; final val outputEvents = 64
    final val processContext = 72
  object EventStruct:
    final val Size = 48; final val busIndex = 0; final val sampleOffset = 4; final val ppqPosition = 8
    final val flags = 16; final val tpe = 18; final val body = 24
  object ProcessContext:
    final val state = 0; final val sampleRate = 8; final val projectTimeSamples = 16; final val projectTimeMusic = 40
    final val barPositionMusic = 48; final val cycleStartMusic = 56; final val cycleEndMusic = 64; final val tempo = 72
    final val timeSigNumerator = 80; final val timeSigDenominator = 84
  object UnitInfo:
    final val id = 0; final val parentUnitId = 4; final val name = 8; final val programListId = 264
  object ProgramListInfo:
    final val id = 0; final val name = 4; final val programCount = 260
  object ParameterInfo:
    final val Size = 792; final val id = 0; final val title = 4; final val shortTitle = 260; final val units = 516
    final val stepCount = 772; final val defaultNormalizedValue = 776; final val unitId = 784; final val flags = 788

  /** `INLINE_UID`: big-endian words, except on Windows where the first 8 bytes follow COM's GUID layout. */
  def uid(l1: Int, l2: Int, l3: Int, l4: Int): Array[Byte] =
    def be(v: Int) = Array((v >>> 24).toByte, (v >>> 16).toByte, (v >>> 8).toByte, v.toByte)
    if LinktimeInfo.isWindows then
      Array(
        l1.toByte, (l1 >>> 8).toByte, (l1 >>> 16).toByte, (l1 >>> 24).toByte,
        (l2 >>> 16).toByte, (l2 >>> 24).toByte, l2.toByte, (l2 >>> 8).toByte
      ) ++ be(l3) ++ be(l4)
    else be(l1) ++ be(l2) ++ be(l3) ++ be(l4)

  val FUnknown: Array[Byte] = uid(0x00000000, 0x00000000, 0xc0000000, 0x00000046)
  val IPluginBase: Array[Byte] = uid(0x22888ddb, 0x156e45ae, 0x8358b348, 0x08190625)
  val IPluginFactory: Array[Byte] = uid(0x7a4d811c, 0x52114a1f, 0xaed9d2ee, 0x0b43bf9f)
  val IPluginFactory2: Array[Byte] = uid(0x0007b650, 0xf24b4c0b, 0xa464edb9, 0xf00b2abb)
  val IPluginFactory3: Array[Byte] = uid(0x4555a2ab, 0xc1234e57, 0x9b122910, 0x36878931)
  val IComponent: Array[Byte] = uid(0xe831ff31, 0xf2d54301, 0x928ebbee, 0x25697802)
  val IAudioProcessor: Array[Byte] = uid(0x42043f99, 0xb7da453c, 0xa569e79d, 0x9aaec33d)
  val IEditController: Array[Byte] = uid(0xdcd7bbe3, 0x7742448d, 0xa874aacc, 0x979c759e)
  val IProcessContextRequirements: Array[Byte] = uid(0x2a654303, 0xef764e3d, 0x95b5fe83, 0x730ef6d0)
  val IComponentHandler: Array[Byte] = uid(0x93a0bea3, 0x0bd045db, 0x8e890b0c, 0xc1e46ac6)
  val IPlugView: Array[Byte] = uid(0x5bc32507, 0xd06049ea, 0xa6151b52, 0x2b755b29)
  val IPlugFrame: Array[Byte] = uid(0x367faf01, 0xafa94693, 0x8d4da2a0, 0xed0882a3)
  val IPlugViewContentScaleSupport: Array[Byte] = uid(0x65ed9690, 0x8ac44525, 0x8aadef7a, 0x72ea703f)
  val IRunLoop: Array[Byte] = uid(0x18c35366, 0x97764f1a, 0x9c5b8385, 0x7a871389)
  val IEventHandler: Array[Byte] = uid(0x561e65c9, 0x13a0496f, 0x813a2c35, 0x654d7983)
  val ITimerHandler: Array[Byte] = uid(0x10bdd94f, 0x41424774, 0x821fad8f, 0xeca72ca9)
  val IUnitInfo: Array[Byte] = uid(0x3d4bd6b5, 0x913a4fd2, 0xa886e768, 0xa5eb92c1)
  val IMidiMapping: Array[Byte] = uid(0xdf0ff9f7, 0x49b74669, 0xb63ab732, 0x7adbf5e5)
  val IHostApplication: Array[Byte] = uid(0x58e595cc, 0xdb2d4969, 0x8b6aaf8c, 0x36a664e5)

  def sameUid(p: Ptr[Byte], id: Array[Byte]): Boolean =
    p != null && {
      var i = 0
      while i < 16 && p(i) == id(i) do i += 1
      i == 16
    }

  def hexToBytes(hex: String): Array[Byte] = hex.grouped(2).map(Integer.parseInt(_, 16).toByte).toArray

  // ---- calling methods of host objects ----

  inline def method(obj: Ptr[Byte], index: Int): Ptr[Byte] = Mem.ptr(Mem.ptr(obj, 0), index * 8)

  def queryInterface(obj: Ptr[Byte], iid: Array[Byte]): Ptr[Byte] =
    if obj == null then null
    else
      val id = stackalloc[Byte](16)
      Mem.copyTo(iid, id)
      val out = stackalloc[Ptr[Byte]]()
      !out = null
      val fn = CFuncPtr.fromPtr[CFuncPtr3[Ptr[Byte], Ptr[Byte], Ptr[Ptr[Byte]], CInt]](method(obj, 0))
      if fn(obj, id, out) == kResultOk then !out else null

  def addRef(obj: Ptr[Byte]): Unit =
    if obj != null then CFuncPtr.fromPtr[CFuncPtr1[Ptr[Byte], CInt]](method(obj, 1)).apply(obj)

  def release(obj: Ptr[Byte]): Unit =
    if obj != null then CFuncPtr.fromPtr[CFuncPtr1[Ptr[Byte], CInt]](method(obj, 2)).apply(obj)
