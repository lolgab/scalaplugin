package scalaplugin.native

import scala.scalanative.unsafe.*
import scala.scalanative.runtime.{fromRawPtr, toRawPtr, Intrinsics}

/** Maps opaque native handles (what C hosts hold) to Scala objects, keeping the objects reachable for the GC.
  *
  * Lookup is lock-free and allocation-free, so it is safe on the audio thread; registration and removal lock.
  */
final class Handles[T <: AnyRef]:
  @volatile private var slots: Array[AnyRef] = new Array[AnyRef](16)
  private var free: List[Int] = Nil
  private var next = 0

  /** Returns a non-null handle for `obj`. */
  def add(obj: T): Ptr[Byte] = synchronized {
    val i = free match
      case h :: t =>
        free = t; h
      case Nil =>
        if next == slots.length then slots = java.util.Arrays.copyOf(slots, slots.length * 2)
        next += 1; next - 1
    slots(i) = obj
    Handles.toPtr(i + 1L)
  }

  /** The object for `handle`, or null if it was removed or never existed. */
  def get(handle: Ptr[Byte]): T =
    val i = Handles.toLong(handle) - 1
    val s = slots
    if i < 0 || i >= s.length then null.asInstanceOf[T] else s(i.toInt).asInstanceOf[T]

  def remove(handle: Ptr[Byte]): Unit = synchronized {
    val i = (Handles.toLong(handle) - 1).toInt
    if i >= 0 && i < next && slots(i) != null then
      slots(i) = null
      free = i :: free
  }

object Handles:
  def toPtr(l: Long): Ptr[Byte] = fromRawPtr[Byte](Intrinsics.castLongToRawPtr(l))
  def toLong(p: Ptr[Byte]): Long = if p == null then 0L else Intrinsics.castRawPtrToLong(toRawPtr(p))
