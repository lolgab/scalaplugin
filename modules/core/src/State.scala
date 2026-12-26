package scalaplugin

import java.io.*

/** The framework's state format, shared by every plugin format:
  *
  * {{{
  * "SPST" magic, int format version (1), int plugin state version,
  * int parameter count, then (UTF id, double plain value) per parameter,
  * int extra length, extra bytes (AudioPlugin.saveExtraState)
  * }}}
  *
  * Loading matches parameters by id, so adding, removing and reordering parameters between versions keeps old projects
  * loading. Unknown ids are ignored; missing ones keep their current value.
  */
object State:
  private val Magic = 0x53505354 // "SPST"
  private val FormatVersion = 1

  def save(plugin: AudioPlugin): Array[Byte] =
    val bytes = ByteArrayOutputStream()
    val out = DataOutputStream(bytes)
    out.writeInt(Magic)
    out.writeInt(FormatVersion)
    out.writeInt(plugin.stateVersion)
    out.writeInt(plugin.params.size)
    for p <- plugin.params do
      out.writeUTF(p.id)
      out.writeDouble(p.value)
    val extraBytes = ByteArrayOutputStream()
    val extraOut = DataOutputStream(extraBytes)
    plugin.saveExtraState(extraOut)
    extraOut.flush()
    out.writeInt(extraBytes.size)
    extraBytes.writeTo(out)
    out.flush()
    bytes.toByteArray

  /** Returns false if `data` is not a state this framework wrote. */
  def load(plugin: AudioPlugin, data: Array[Byte]): Boolean =
    try
      val in = DataInputStream(ByteArrayInputStream(data))
      if in.readInt() != Magic then false
      else
        val format = in.readInt()
        if format > FormatVersion then false
        else
          val version = in.readInt()
          val count = in.readInt()
          for _ <- 0 until count do
            val id = in.readUTF()
            val v = in.readDouble()
            plugin.paramById(id).foreach(_.value = v)
          val extraLen = in.readInt()
          val extra = new Array[Byte](extraLen)
          in.readFully(extra)
          plugin.loadExtraState(DataInputStream(ByteArrayInputStream(extra)), version)
          true
    catch case _: IOException => false
