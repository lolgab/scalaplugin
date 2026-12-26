package scalaplugin

/** MD5, used only to derive stable identifiers (VST3 class ids) from plugin ids. Not for security. */
object Md5:
  private val S = Array(
    7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
    4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21
  )
  private val K = Array.tabulate(64)(i => (math.abs(math.sin(i + 1.0)) * 4294967296.0).toLong.toInt)

  def digest(input: Array[Byte]): Array[Byte] =
    val bitLen = input.length.toLong * 8
    val padLen = ((input.length + 8) / 64 + 1) * 64
    val msg = new Array[Byte](padLen)
    System.arraycopy(input, 0, msg, 0, input.length)
    msg(input.length) = 0x80.toByte
    for i <- 0 until 8 do msg(padLen - 8 + i) = (bitLen >>> (8 * i)).toByte
    var a0 = 0x67452301
    var b0 = 0xefcdab89
    var c0 = 0x98badcfe
    var d0 = 0x10325476
    val m = new Array[Int](16)
    var chunk = 0
    while chunk < padLen do
      for i <- 0 until 16 do
        val j = chunk + i * 4
        m(i) = (msg(j) & 0xff) | ((msg(j + 1) & 0xff) << 8) | ((msg(j + 2) & 0xff) << 16) | ((msg(j + 3) & 0xff) << 24)
      var a = a0; var b = b0; var c = c0; var d = d0
      for i <- 0 until 64 do
        var f = 0
        var g = 0
        if i < 16 then { f = (b & c) | (~b & d); g = i }
        else if i < 32 then { f = (d & b) | (~d & c); g = (5 * i + 1) % 16 }
        else if i < 48 then { f = b ^ c ^ d; g = (3 * i + 5) % 16 }
        else { f = c ^ (b | ~d); g = (7 * i) % 16 }
        f = f + a + K(i) + m(g)
        a = d; d = c; c = b
        b = b + Integer.rotateLeft(f, S(i))
      a0 += a; b0 += b; c0 += c; d0 += d
      chunk += 64
    val out = new Array[Byte](16)
    for (v, k) <- Seq(a0, b0, c0, d0).zipWithIndex; i <- 0 until 4 do out(k * 4 + i) = (v >>> (8 * i)).toByte
    out

  def hex(s: String): String = digest(s.getBytes("UTF-8")).map(b => f"${b & 0xff}%02x").mkString
