package scalaplugin.native

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*
import scala.scalanative.libc.{stdlib, string}

/** Raw memory helpers for C structs laid out by hand (byte offsets), shared by the format bindings. */
object Mem:
  inline def i8(p: Ptr[Byte], off: Int): Byte = !(p + off)
  inline def u8(p: Ptr[Byte], off: Int): Int = (!(p + off)) & 0xff
  inline def i16(p: Ptr[Byte], off: Int): Short = !((p + off).asInstanceOf[Ptr[Short]])
  inline def i32(p: Ptr[Byte], off: Int): Int = !((p + off).asInstanceOf[Ptr[Int]])
  inline def i64(p: Ptr[Byte], off: Int): Long = !((p + off).asInstanceOf[Ptr[Long]])
  inline def f32(p: Ptr[Byte], off: Int): Float = !((p + off).asInstanceOf[Ptr[Float]])
  inline def f64(p: Ptr[Byte], off: Int): Double = !((p + off).asInstanceOf[Ptr[Double]])
  inline def ptr(p: Ptr[Byte], off: Int): Ptr[Byte] = !((p + off).asInstanceOf[Ptr[Ptr[Byte]]])

  inline def setI8(p: Ptr[Byte], off: Int, v: Byte): Unit = !(p + off) = v
  inline def setI16(p: Ptr[Byte], off: Int, v: Short): Unit = !((p + off).asInstanceOf[Ptr[Short]]) = v
  inline def setI32(p: Ptr[Byte], off: Int, v: Int): Unit = !((p + off).asInstanceOf[Ptr[Int]]) = v
  inline def setI64(p: Ptr[Byte], off: Int, v: Long): Unit = !((p + off).asInstanceOf[Ptr[Long]]) = v
  inline def setF32(p: Ptr[Byte], off: Int, v: Float): Unit = !((p + off).asInstanceOf[Ptr[Float]]) = v
  inline def setF64(p: Ptr[Byte], off: Int, v: Double): Unit = !((p + off).asInstanceOf[Ptr[Double]]) = v
  inline def setPtr(p: Ptr[Byte], off: Int, v: Ptr[Byte]): Unit = !((p + off).asInstanceOf[Ptr[Ptr[Byte]]]) = v
  inline def setFn(p: Ptr[Byte], off: Int, f: CFuncPtr): Unit = setPtr(p, off, fnPtr(f))
  inline def fnPtr(f: CFuncPtr): Ptr[Byte] = CFuncPtr.toPtr(f).asInstanceOf[Ptr[Byte]]

  /** Zeroed memory that is never freed (descriptors, vtables). */
  def permanent(size: Int): Ptr[Byte] = stdlib.calloc(1.toCSize, size.toCSize)

  def calloc(size: Int): Ptr[Byte] = stdlib.calloc(1.toCSize, size.toCSize)
  def free(p: Ptr[Byte]): Unit = stdlib.free(p)

  /** A NUL-terminated UTF-8 copy of `s` that is never freed. */
  def permanentCString(s: String): CString =
    val bytes = s.getBytes("UTF-8")
    val p = permanent(bytes.length + 1)
    var i = 0
    while i < bytes.length do
      p(i) = bytes(i)
      i += 1
    p

  def bytes(p: Ptr[Byte], n: Int): Array[Byte] =
    val a = new Array[Byte](n)
    var i = 0
    while i < n do
      a(i) = p(i)
      i += 1
    a

  def copyTo(a: Array[Byte], p: Ptr[Byte]): Unit =
    var i = 0
    while i < a.length do
      p(i) = a(i)
      i += 1

  /** Writes `s` as UTF-8 into a C char buffer of `size` bytes, truncated and NUL-terminated. */
  def writeCString(s: String, dst: Ptr[Byte], size: Int): Unit =
    val b = s.getBytes("UTF-8")
    var n = math.min(b.length, size - 1)
    // do not cut a UTF-8 sequence in half
    while n > 0 && n < b.length && (b(n) & 0xc0) == 0x80 do n -= 1
    var i = 0
    while i < n do
      dst(i) = b(i)
      i += 1
    dst(n) = 0.toByte

  /** Writes `s` as UTF-16 into a buffer of `chars` char16 units, truncated and NUL-terminated. */
  def writeUtf16(s: String, dst: Ptr[Byte], chars: Int): Unit =
    val n = math.min(s.length, chars - 1)
    var i = 0
    while i < n do
      setI16(dst, i * 2, s.charAt(i).toShort)
      i += 1
    setI16(dst, n * 2, 0)

  def readUtf16(src: Ptr[Byte], maxChars: Int = 4096): String =
    val sb = new java.lang.StringBuilder
    var i = 0
    var c = i16(src, 0)
    while c != 0 && i < maxChars do
      sb.append(c.toChar)
      i += 1
      c = i16(src, i * 2)
    sb.toString

  def strlen(p: CString): Int = string.strlen(p).toInt
