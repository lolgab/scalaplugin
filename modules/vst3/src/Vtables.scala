package scalaplugin.vst3

import scala.scalanative.unsafe.*
import scalaplugin.native.Mem
import Vst3Abi.*
import Vst3Instance.{at, guard}

/** The function tables of [[Vst3Instance]]'s interfaces, shared by every instance. Each function finds its instance
  * from the interface pointer and the interface's offset in the object.
  */
private[vst3] object Vtables:
  private type QI = CFuncPtr3[Ptr[Byte], Ptr[Byte], Ptr[Ptr[Byte]], CInt]
  private type Ref = CFuncPtr1[Ptr[Byte], CInt]

  private def table(fns: CFuncPtr*): Ptr[Byte] =
    val p = Mem.permanent(fns.size * 8)
    for (f, i) <- fns.zipWithIndex do Mem.setFn(p, i * 8, f)
    p

  private def bool(b: Byte): Boolean = b != 0

  // lambda literal -> C function pointer, with the parameter types taken from the lambda
  private inline def f1[A: Tag, R: Tag](inline f: A => R): CFuncPtr = CFuncPtr1.fromScalaFunction[A, R](f)
  private inline def f2[A: Tag, B: Tag, R: Tag](inline f: (A, B) => R): CFuncPtr = CFuncPtr2.fromScalaFunction[A, B, R](f)
  private inline def f3[A: Tag, B: Tag, C: Tag, R: Tag](inline f: (A, B, C) => R): CFuncPtr =
    CFuncPtr3.fromScalaFunction[A, B, C, R](f)
  private inline def f4[A: Tag, B: Tag, C: Tag, D: Tag, R: Tag](inline f: (A, B, C, D) => R): CFuncPtr =
    CFuncPtr4.fromScalaFunction[A, B, C, D, R](f)
  private inline def f5[A: Tag, B: Tag, C: Tag, D: Tag, E: Tag, R: Tag](inline f: (A, B, C, D, E) => R): CFuncPtr =
    CFuncPtr5.fromScalaFunction[A, B, C, D, E, R](f)
  private inline def f6[A: Tag, B: Tag, C: Tag, D: Tag, E: Tag, F: Tag, R: Tag](inline f: (A, B, C, D, E, F) => R): CFuncPtr =
    CFuncPtr6.fromScalaFunction[A, B, C, D, E, F, R](f)

  // ---- IComponent (offset 0) ----
  lazy val component: Ptr[Byte] = table(
    f3((t: Ptr[Byte], iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]) => at(t, 0).queryInterface(iid, obj)),
    f1((t: Ptr[Byte]) => at(t, 0).addRef()),
    f1((t: Ptr[Byte]) => at(t, 0).release()),
    f2((t: Ptr[Byte], ctx: Ptr[Byte]) => guard("initialize")(at(t, 0).initialize(ctx))),
    f1((t: Ptr[Byte]) => guard("terminate")(at(t, 0).terminate())),
    f2((_: Ptr[Byte], _: Ptr[Byte]) => kNotImplemented), // getControllerClassId: no separate controller
    f2((_: Ptr[Byte], _: CInt) => kNotImplemented), // setIoMode
    f3((t: Ptr[Byte], tpe: CInt, dir: CInt) => at(t, 0).getBusCount(tpe, dir)),
    f5((t: Ptr[Byte], tpe: CInt, dir: CInt, i: CInt, out: Ptr[Byte]) =>
      guard("getBusInfo")(at(t, 0).getBusInfo(tpe, dir, i, out))),
    f3((_: Ptr[Byte], _: Ptr[Byte], _: Ptr[Byte]) => kNotImplemented), // getRoutingInfo
    f5((t: Ptr[Byte], tpe: CInt, dir: CInt, i: CInt, state: Byte) => at(t, 0).activateBus(tpe, dir, i, bool(state))),
    f2((t: Ptr[Byte], state: Byte) => guard("setActive")(at(t, 0).setActive(bool(state)))),
    f2((t: Ptr[Byte], s: Ptr[Byte]) => guard("setState")(at(t, 0).setState(s))),
    f2((t: Ptr[Byte], s: Ptr[Byte]) => guard("getState")(at(t, 0).getState(s)))
  )

  // ---- IAudioProcessor (offset 8) ----
  lazy val processor: Ptr[Byte] = table(
    f3((t: Ptr[Byte], iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]) => at(t, 8).queryInterface(iid, obj)),
    f1((t: Ptr[Byte]) => at(t, 8).addRef()),
    f1((t: Ptr[Byte]) => at(t, 8).release()),
    f5((t: Ptr[Byte], ins: Ptr[Long], nIns: CInt, outs: Ptr[Long], nOuts: CInt) =>
      at(t, 8).setBusArrangements(ins, nIns, outs, nOuts)),
    f4((t: Ptr[Byte], dir: CInt, i: CInt, arr: Ptr[Long]) => at(t, 8).getBusArrangement(dir, i, arr)),
    f2((_: Ptr[Byte], size: CInt) => if size == kSample32 then kResultTrue else kResultFalse),
    f1((t: Ptr[Byte]) => at(t, 8).latency),
    f2((t: Ptr[Byte], setup: Ptr[Byte]) => guard("setupProcessing")(at(t, 8).setupProcessing(setup))),
    f2((_: Ptr[Byte], _: Byte) => kResultOk), // setProcessing
    f2((t: Ptr[Byte], data: Ptr[Byte]) => guard("process")(at(t, 8).process(data))),
    f1((t: Ptr[Byte]) => at(t, 8).tail)
  )

  // ---- IEditController (offset 16) ----
  lazy val controller: Ptr[Byte] = table(
    f3((t: Ptr[Byte], iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]) => at(t, 16).queryInterface(iid, obj)),
    f1((t: Ptr[Byte]) => at(t, 16).addRef()),
    f1((t: Ptr[Byte]) => at(t, 16).release()),
    f2((t: Ptr[Byte], ctx: Ptr[Byte]) => guard("initialize")(at(t, 16).initialize(ctx))),
    f1((t: Ptr[Byte]) => guard("terminate")(at(t, 16).terminate())),
    f2((_: Ptr[Byte], _: Ptr[Byte]) => kResultOk), // setComponentState: component and controller share the state
    f2((_: Ptr[Byte], _: Ptr[Byte]) => kResultOk), // setState (controller-only state)
    f2((_: Ptr[Byte], _: Ptr[Byte]) => kResultOk), // getState
    f1((t: Ptr[Byte]) => at(t, 16).controllerParams.size),
    f3((t: Ptr[Byte], i: CInt, out: Ptr[Byte]) => guard("getParameterInfo")(at(t, 16).getParameterInfo(i, out))),
    f4((t: Ptr[Byte], id: CInt, n: CDouble, out: Ptr[Byte]) =>
      guard("getParamStringByValue")(at(t, 16).getParamStringByValue(id, n, out))),
    f4((t: Ptr[Byte], id: CInt, s: Ptr[Byte], out: Ptr[CDouble]) =>
      guard("getParamValueByString")(at(t, 16).getParamValueByString(id, s, out))),
    f3((t: Ptr[Byte], id: CInt, n: CDouble) => at(t, 16).toPlain(id, n)),
    f3((t: Ptr[Byte], id: CInt, v: CDouble) => at(t, 16).toNormalized(id, v)),
    f2((t: Ptr[Byte], id: CInt) => at(t, 16).getParamNormalized(id)),
    f3((t: Ptr[Byte], id: CInt, n: CDouble) => at(t, 16).setParamNormalized(id, n)),
    f2((t: Ptr[Byte], h: Ptr[Byte]) => at(t, 16).setHandler(h)),
    f2((t: Ptr[Byte], name: CString) =>
      try at(t, 16).createView(name)
      catch
        case scala.util.control.NonFatal(e) =>
          System.err.println(s"scalaplugin VST3: exception in createView: $e")
          null)
  )

  // ---- IProcessContextRequirements (offset 24) ----
  // kNeedProjectTimeMusic | kNeedBarPositionMusic | kNeedCycleMusic | kNeedTempo | kNeedTimeSignature | kNeedTransportState
  private final val ContextNeeds = (1 << 2) | (1 << 3) | (1 << 4) | (1 << 6) | (1 << 7) | (1 << 10)
  lazy val contextRequirements: Ptr[Byte] = table(
    f3((t: Ptr[Byte], iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]) => at(t, 24).queryInterface(iid, obj)),
    f1((t: Ptr[Byte]) => at(t, 24).addRef()),
    f1((t: Ptr[Byte]) => at(t, 24).release()),
    f1((_: Ptr[Byte]) => ContextNeeds)
  )

  // ---- IMidiMapping (offset 40) ----
  lazy val midiMapping: Ptr[Byte] = table(
    f3((t: Ptr[Byte], iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]) => at(t, 40).queryInterface(iid, obj)),
    f1((t: Ptr[Byte]) => at(t, 40).addRef()),
    f1((t: Ptr[Byte]) => at(t, 40).release()),
    f5((t: Ptr[Byte], bus: CInt, channel: CShort, controller: CShort, id: Ptr[CInt]) =>
      at(t, 40).getMidiControllerAssignment(bus, channel, controller, id))
  )

  // ---- IUnitInfo (offset 48) ----
  lazy val unitInfo: Ptr[Byte] = table(
    f3((t: Ptr[Byte], iid: Ptr[Byte], obj: Ptr[Ptr[Byte]]) => at(t, 48).queryInterface(iid, obj)),
    f1((t: Ptr[Byte]) => at(t, 48).addRef()),
    f1((t: Ptr[Byte]) => at(t, 48).release()),
    f1((t: Ptr[Byte]) => at(t, 48).getUnitCount),
    f3((t: Ptr[Byte], i: CInt, out: Ptr[Byte]) => at(t, 48).getUnitInfo(i, out)),
    f1((t: Ptr[Byte]) => at(t, 48).getProgramListCount),
    f3((t: Ptr[Byte], i: CInt, out: Ptr[Byte]) => at(t, 48).getProgramListInfo(i, out)),
    f4((t: Ptr[Byte], list: CInt, i: CInt, out: Ptr[Byte]) =>
      guard("getProgramName")(at(t, 48).getProgramName(list, i, out))),
    f5((_: Ptr[Byte], _: CInt, _: CInt, _: CString, _: Ptr[Byte]) => kResultFalse), // getProgramInfo
    f3((_: Ptr[Byte], _: CInt, _: CInt) => kResultFalse), // hasProgramPitchNames
    f5((_: Ptr[Byte], _: CInt, _: CInt, _: CShort, _: Ptr[Byte]) => kResultFalse), // getProgramPitchName
    f1((_: Ptr[Byte]) => 0), // getSelectedUnit: the root
    f2((_: Ptr[Byte], _: CInt) => kResultOk), // selectUnit
    f6((_: Ptr[Byte], _: CInt, _: CInt, _: CInt, _: CInt, unit: Ptr[CInt]) => { !unit = 0; kResultOk }), // getUnitByBus
    f4((_: Ptr[Byte], _: CInt, _: CInt, _: Ptr[Byte]) => kNotImplemented) // setUnitProgramData
  )
