package scalaplugin.vst3

import scala.scalanative.unsafe.*
import scala.util.control.NonFatal
import scalaplugin.*
import scalaplugin.native.Mem
import Vst3Abi.*

/** The VST3 module entry points and the plugin factory (`IPluginFactory3`), a static object. */
object Vst3:
  private lazy val plugins = Registry.plugins
  private lazy val cids: IndexedSeq[Array[Byte]] = plugins.map(p => hexToBytes(p.info.vst3Uid))

  @exported("GetPluginFactory")
  def getPluginFactory(): Ptr[Byte] =
    try
      plugins // initialize before the host calls anything else
      factory
    catch
      case NonFatal(e) =>
        System.err.println(s"scalaplugin VST3: GetPluginFactory failed: $e")
        null

  // Platform module entry points: nothing to do, the runtime is initialized when the library loads.
  @exported("ModuleEntry") def moduleEntry(sharedLibraryHandle: Ptr[Byte]): Byte = 1
  @exported("ModuleExit") def moduleExit(): Byte = 1
  @exported("bundleEntry") def bundleEntry(bundleRef: Ptr[Byte]): Byte = 1
  @exported("bundleExit") def bundleExit(): Byte = 1
  @exported("InitDll") def initDll(): Byte = 1
  @exported("ExitDll") def exitDll(): Byte = 1

  private lazy val factory: Ptr[Byte] =
    val obj = Mem.permanent(8)
    Mem.setPtr(obj, 0, factoryVtable)
    obj

  private def vendorOf: String = plugins.headOption.map(_.info.vendor).getOrElse("")

  private def subcategories(info: PluginInfo): String =
    val main = info.category match
      case Category.Instrument => "Instrument"
      case Category.Analyzer   => "Fx|Analyzer"
      case Category.MidiEffect => "Fx"
      case Category.Effect     => "Fx"
    val sub = info.subcategory.vst3
    if sub.isEmpty || main.contains(sub) then main else s"$main|$sub"

  private def fillFactoryInfo(out: Ptr[Byte]): Int =
    val info = plugins.headOption.map(_.info)
    Mem.writeCString(vendorOf, out + FactoryInfo.vendor, 64)
    Mem.writeCString(info.map(_.url).getOrElse(""), out + FactoryInfo.url, 256)
    Mem.writeCString(info.map(_.email).getOrElse(""), out + FactoryInfo.email, 128)
    Mem.setI32(out, FactoryInfo.flags, FactoryInfo.kUnicode)
    kResultOk

  private def fillClassInfo(index: Int, out: Ptr[Byte]): Int =
    if index < 0 || index >= plugins.size then kInvalidArgument
    else
      val info = plugins(index).info
      Mem.copyTo(cids(index), out + ClassInfo.cid)
      Mem.setI32(out, ClassInfo.cardinality, kManyInstances)
      Mem.writeCString("Audio Module Class", out + ClassInfo.category, 32)
      Mem.writeCString(info.name, out + ClassInfo.name, 64)
      kResultOk

  private def fillClassInfo2(index: Int, out: Ptr[Byte]): Int =
    val r = fillClassInfo(index, out)
    if r == kResultOk then
      val info = plugins(index).info
      Mem.setI32(out, ClassInfo2.classFlags, 0)
      Mem.writeCString(subcategories(info), out + ClassInfo2.subCategories, 128)
      Mem.writeCString(info.vendor, out + ClassInfo2.vendor, 64)
      Mem.writeCString(info.version, out + ClassInfo2.version, 64)
      Mem.writeCString(SdkVersion, out + ClassInfo2.sdkVersion, 64)
    r

  private def fillClassInfoW(index: Int, out: Ptr[Byte]): Int =
    if index < 0 || index >= plugins.size then kInvalidArgument
    else
      import ClassInfoW as W
      val info = plugins(index).info
      Mem.copyTo(cids(index), out + W.cid)
      Mem.setI32(out, W.cardinality, kManyInstances)
      Mem.writeCString("Audio Module Class", out + W.category, 32)
      Mem.writeUtf16(info.name, out + W.name, 64)
      Mem.setI32(out, W.classFlags, 0)
      Mem.writeCString(subcategories(info), out + W.subCategories, 128)
      Mem.writeUtf16(info.vendor, out + W.vendor, 64)
      Mem.writeUtf16(info.version, out + W.version, 64)
      Mem.writeUtf16(SdkVersion, out + W.sdkVersion, 64)
      kResultOk

  private def createInstance(cid: Ptr[Byte], iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]): Int =
    !obj = null
    val i = cids.indexWhere(c => sameUid(cid, c))
    if i < 0 then kNoInterface
    else
      val inst = Vst3Instance(plugins(i))
      val r = inst.queryInterface(iid, obj)
      if r != kResultOk then
        // nobody holds it: take one reference and drop it to free the object
        inst.addRef()
        inst.release()
      r

  private def factoryQueryInterface(t: Ptr[Byte], iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]): Int =
    if sameUid(iid, FUnknown) || sameUid(iid, IPluginFactory) || sameUid(iid, IPluginFactory2) ||
      sameUid(iid, IPluginFactory3)
    then
      !obj = t
      kResultOk
    else
      !obj = null
      kNoInterface

  private def guard(where: String)(body: => Int): Int =
    try body
    catch
      case NonFatal(e) =>
        System.err.println(s"scalaplugin VST3: exception in factory $where: $e")
        e.printStackTrace()
        kInternalError

  private lazy val factoryVtable: Ptr[Byte] =
    val fns: Seq[CFuncPtr] = Seq(
      CFuncPtr3.fromScalaFunction[Ptr[Byte], Ptr[Byte], Ptr[Ptr[Byte]], CInt]((t, iid, obj) => factoryQueryInterface(t, iid, obj)),
      CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](_ => 1), // addRef: static object
      CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](_ => 1), // release
      CFuncPtr2.fromScalaFunction[Ptr[Byte], Ptr[Byte], CInt]((_, out) => guard("getFactoryInfo")(fillFactoryInfo(out))),
      CFuncPtr1.fromScalaFunction[Ptr[Byte], CInt](_ => plugins.size),
      CFuncPtr3.fromScalaFunction[Ptr[Byte], CInt, Ptr[Byte], CInt]((_, i, out) => guard("getClassInfo")(fillClassInfo(i, out))),
      CFuncPtr4.fromScalaFunction[Ptr[Byte], Ptr[Byte], Ptr[Byte], Ptr[Ptr[Byte]], CInt]((_, cid, iid, obj) =>
        guard("createInstance")(createInstance(cid, iid, obj))
      ),
      CFuncPtr3.fromScalaFunction[Ptr[Byte], CInt, Ptr[Byte], CInt]((_, i, out) => guard("getClassInfo2")(fillClassInfo2(i, out))),
      CFuncPtr3.fromScalaFunction[Ptr[Byte], CInt, Ptr[Byte], CInt]((_, i, out) => guard("getClassInfoUnicode")(fillClassInfoW(i, out))),
      CFuncPtr2.fromScalaFunction[Ptr[Byte], Ptr[Byte], CInt]((_, _) => kResultOk) // setHostContext
    )
    val p = Mem.permanent(fns.size * 8)
    for (f, i) <- fns.zipWithIndex do Mem.setFn(p, i * 8, f)
    p

  /** The metadata generator for `Contents/Resources/moduleinfo.json`. */
  val moduleInfoGenerator: Metadata.Generator = (ps, dir, options) =>
    def q(s: String) = "\"" + s.flatMap {
      case '"'  => "\\\""
      case '\\' => "\\\\"
      case c if c < ' ' => f"\\u${c.toInt}%04x"
      case c    => c.toString
    } + "\""
    val first = ps.headOption.map(_.info)
    val classes = ps.map { d =>
      val i = d.info
      s"""    {
         |      "CID": ${q(i.vst3Uid)},
         |      "Category": "Audio Module Class",
         |      "Name": ${q(i.name)},
         |      "Vendor": ${q(i.vendor)},
         |      "Version": ${q(i.version)},
         |      "SDKVersion": ${q(SdkVersion)},
         |      "Sub Categories": [${subcategories(i).split('|').map(q).mkString(", ")}],
         |      "Class Flags": 0,
         |      "Cardinality": $kManyInstances,
         |      "Snapshots": []
         |    }""".stripMargin
    }
    val json =
      s"""{
         |  "Name": ${q(options.getOrElse("name", first.map(_.name).getOrElse("")))},
         |  "Version": ${q(first.map(_.version).getOrElse("1.0.0"))},
         |  "Factory Info": {
         |    "Vendor": ${q(first.map(_.vendor).getOrElse(""))},
         |    "URL": ${q(first.map(_.url).getOrElse(""))},
         |    "E-Mail": ${q(first.map(_.email).getOrElse(""))},
         |    "Flags": {
         |      "Unicode": true,
         |      "Classes Discardable": false,
         |      "Component Non Discardable": false
         |    }
         |  },
         |  "Compatibility": [],
         |  "Classes": [
         |${classes.mkString(",\n")}
         |  ]
         |}
         |""".stripMargin
    Metadata.writeString(dir.resolve("moduleinfo.json"), json)
