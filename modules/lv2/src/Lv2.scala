package scalaplugin.lv2

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import scalaplugin.*
import scalaplugin.native.{Handles, Mem}
import scala.util.control.NonFatal

/** LV2 URIs used by the binding. */
object Uris:
  final val UridMap = "http://lv2plug.in/ns/ext/urid#map"
  final val Options = "http://lv2plug.in/ns/ext/options#options"
  final val MaxBlockLength = "http://lv2plug.in/ns/ext/buf-size#maxBlockLength"
  final val NominalBlockLength = "http://lv2plug.in/ns/ext/buf-size#nominalBlockLength"
  final val StateInterface = "http://lv2plug.in/ns/ext/state#interface"
  final val AtomSequence = "http://lv2plug.in/ns/ext/atom#Sequence"
  final val AtomChunk = "http://lv2plug.in/ns/ext/atom#Chunk"
  final val AtomObject = "http://lv2plug.in/ns/ext/atom#Object"
  final val AtomBlank = "http://lv2plug.in/ns/ext/atom#Blank"
  final val AtomInt = "http://lv2plug.in/ns/ext/atom#Int"
  final val AtomLong = "http://lv2plug.in/ns/ext/atom#Long"
  final val AtomFloat = "http://lv2plug.in/ns/ext/atom#Float"
  final val AtomDouble = "http://lv2plug.in/ns/ext/atom#Double"
  final val MidiEvent = "http://lv2plug.in/ns/ext/midi#MidiEvent"
  final val TimePosition = "http://lv2plug.in/ns/ext/time#Position"
  final val TimeFrame = "http://lv2plug.in/ns/ext/time#frame"
  final val TimeSpeed = "http://lv2plug.in/ns/ext/time#speed"
  final val TimeBpm = "http://lv2plug.in/ns/ext/time#beatsPerMinute"
  final val TimeBar = "http://lv2plug.in/ns/ext/time#bar"
  final val TimeBarBeat = "http://lv2plug.in/ns/ext/time#barBeat"
  final val TimeBeatUnit = "http://lv2plug.in/ns/ext/time#beatUnit"
  final val TimeBeatsPerBar = "http://lv2plug.in/ns/ext/time#beatsPerBar"

/** The LV2 entry point (`lv2_descriptor`) and the C callbacks of every plugin instance. */
object Lv2:
  private type MapFn = CFuncPtr2[Ptr[Byte], CString, CInt]
  private type StoreFn = CFuncPtr6[Ptr[Byte], CInt, Ptr[Byte], CSize, CInt, CInt, CInt]
  private type RetrieveFn = CFuncPtr5[Ptr[Byte], CInt, Ptr[CSize], Ptr[CInt], Ptr[CInt], Ptr[Byte]]

  private[lv2] val instances = Handles[Lv2Instance]()

  // LV2_Descriptor: URI, instantiate, connect_port, activate, run, deactivate, cleanup, extension_data
  private lazy val descriptors: IndexedSeq[Ptr[Byte]] =
    Registry.plugins.map { d =>
      val p = Mem.permanent(8 * 8)
      Mem.setPtr(p, 0, Mem.permanentCString(d.info.lv2PluginUri))
      Mem.setFn(p, 8, instantiateFn)
      Mem.setFn(p, 16, connectPortFn)
      Mem.setFn(p, 24, activateFn)
      Mem.setFn(p, 32, runFn)
      Mem.setFn(p, 40, deactivateFn)
      Mem.setFn(p, 48, cleanupFn)
      Mem.setFn(p, 56, extensionDataFn)
      p
    }

  // LV2_State_Interface: save, restore
  private lazy val stateInterface: Ptr[Byte] =
    val p = Mem.permanent(16)
    Mem.setFn(p, 0, stateSaveFn)
    Mem.setFn(p, 8, stateRestoreFn)
    p

  @exported("lv2_descriptor")
  def lv2Descriptor(index: CInt): Ptr[Byte] =
    try
      val ds = descriptors
      if index >= 0 && index < ds.size then ds(index) else null
    catch
      case NonFatal(t) =>
        report("lv2_descriptor", t)
        null

  private[lv2] def report(where: String, t: Throwable): Unit =
    System.err.println(s"scalaplugin LV2: exception in $where: $t")
    t.printStackTrace()

  /** The value of feature `uri`, or null. `features` is a NULL-terminated array of `LV2_Feature*` (URI, data). */
  private[lv2] def feature(features: Ptr[Ptr[Byte]], uri: String): Ptr[Byte] =
    if features == null then null
    else
      var i = 0
      var result: Ptr[Byte] = null
      while result == null && features(i) != null do
        val f = features(i)
        if fromCString(Mem.ptr(f, 0)) == uri then result = Mem.ptr(f, 8)
        i += 1
      result

  /** Builds an URID mapper from the `urid:map` feature's data (`LV2_URID_Map`: handle, map). */
  private[lv2] def mapper(map: Ptr[Byte]): String => Int =
    val handle = Mem.ptr(map, 0)
    val fn = CFuncPtr.fromPtr[MapFn](Mem.ptr(map, 8))
    uri => Zone(fn(handle, toCString(uri)))

  private def localMapper(): String => Int =
    val table = scala.collection.mutable.HashMap.empty[String, Int]
    uri => table.getOrElseUpdate(uri, table.size + 1)

  private val instantiateFn = CFuncPtr4.fromScalaFunction[Ptr[Byte], CDouble, CString, Ptr[Ptr[Byte]], Ptr[Byte]] {
    (descriptor, rate, bundlePath, features) =>
      try
        val i = descriptors.indexWhere(_ == descriptor)
        if i < 0 then null
        else
          val mapFeature = feature(features, Uris.UridMap)
          // without urid:map (e.g. lv2apply) the host sends no atoms; a private table keeps the code paths uniform
          val map = if mapFeature == null then localMapper() else mapper(mapFeature)
          val inst = Lv2Instance(Registry.plugins(i), rate, map, maxBlock(features, map))
          instances.add(inst)
      catch
        case NonFatal(t) =>
          report("instantiate", t)
          null
  }

  /** `bufsz:maxBlockLength` (or nominal) from the `options` feature: an array of `LV2_Options_Option`
    * {context, subject, key, size, type: u32; value: ptr}, terminated by key 0.
    */
  private def maxBlock(features: Ptr[Ptr[Byte]], map: String => Int): Int =
    val opts = feature(features, Uris.Options)
    if opts == null then 4096
    else
      val maxKey = map(Uris.MaxBlockLength)
      val nominalKey = map(Uris.NominalBlockLength)
      val intType = map(Uris.AtomInt)
      var o = opts
      var max = 0
      var nominal = 0
      while Mem.i32(o, 8) != 0 do
        val key = Mem.i32(o, 8)
        if Mem.i32(o, 16) == intType && Mem.ptr(o, 24) != null then
          if key == maxKey then max = Mem.i32(Mem.ptr(o, 24), 0)
          else if key == nominalKey then nominal = Mem.i32(Mem.ptr(o, 24), 0)
        o = o + 32
      if max > 0 then max else if nominal > 0 then nominal else 4096

  private val connectPortFn = CFuncPtr3.fromScalaFunction[Ptr[Byte], CInt, Ptr[Byte], Unit] { (h, port, data) =>
    val inst = instances.get(h)
    if inst != null then inst.connect(port, data)
  }

  private val activateFn = CFuncPtr1.fromScalaFunction[Ptr[Byte], Unit] { h =>
    try
      val inst = instances.get(h)
      if inst != null then inst.activate()
    catch case NonFatal(t) => report("activate", t)
  }

  private val runFn = CFuncPtr2.fromScalaFunction[Ptr[Byte], CInt, Unit] { (h, n) =>
    try
      val inst = instances.get(h)
      if inst != null then inst.run(n)
    catch case NonFatal(t) => report("run", t)
  }

  private val deactivateFn = CFuncPtr1.fromScalaFunction[Ptr[Byte], Unit] { h =>
    try
      val inst = instances.get(h)
      if inst != null then inst.deactivate()
    catch case NonFatal(t) => report("deactivate", t)
  }

  private val cleanupFn = CFuncPtr1.fromScalaFunction[Ptr[Byte], Unit] { h =>
    try
      val inst = instances.get(h)
      if inst != null then inst.cleanup()
      instances.remove(h)
    catch case NonFatal(t) => report("cleanup", t)
  }

  private val extensionDataFn = CFuncPtr1.fromScalaFunction[CString, Ptr[Byte]] { uri =>
    if uri != null && fromCString(uri) == Uris.StateInterface then stateInterface else null
  }

  private final val StatusSuccess = 0
  private final val StatusErrUnknown = 1
  private final val StateIsPod = 1
  private final val StateIsPortable = 2

  private val stateSaveFn =
    CFuncPtr5.fromScalaFunction[Ptr[Byte], Ptr[Byte], Ptr[Byte], CInt, Ptr[Ptr[Byte]], CInt] {
      (h, store, storeHandle, _, _) =>
        try
          val inst = instances.get(h)
          if inst == null then StatusErrUnknown
          else
            val bytes = State.save(inst.plugin)
            val buf = Mem.calloc(math.max(1, bytes.length))
            Mem.copyTo(bytes, buf)
            val fn = CFuncPtr.fromPtr[StoreFn](store)
            val r = fn(storeHandle, inst.stateKey, buf, bytes.length.toCSize, inst.chunkType, StateIsPod | StateIsPortable)
            Mem.free(buf)
            r
        catch
          case NonFatal(t) =>
            report("state save", t)
            StatusErrUnknown
    }

  private val stateRestoreFn =
    CFuncPtr5.fromScalaFunction[Ptr[Byte], Ptr[Byte], Ptr[Byte], CInt, Ptr[Ptr[Byte]], CInt] {
      (h, retrieve, retrieveHandle, _, _) =>
        try
          val inst = instances.get(h)
          if inst == null then StatusErrUnknown
          else
            val size = stackalloc[CSize]()
            val tpe = stackalloc[CInt]()
            val flags = stackalloc[CInt]()
            val fn = CFuncPtr.fromPtr[RetrieveFn](retrieve)
            val data = fn(retrieveHandle, inst.stateKey, size, tpe, flags)
            if data != null && !tpe == inst.chunkType then
              State.load(inst.plugin, Mem.bytes(data, (!size).toInt))
            StatusSuccess
        catch
          case NonFatal(t) =>
            report("state restore", t)
            StatusErrUnknown
    }
