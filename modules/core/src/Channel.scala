package scalaplugin

import scala.scalanative.unsafe.*

/** One channel of audio for the current block: the host's samples, read and written in place. Valid only during the
  * `process` call that received it.
  *
  * {{{
  * val left = buffer.out(0)
  * left(i) = left(i) * gain
  * buffer.out(1)(i) *= gain
  * }}}
  *
  * A value class: passing it around does not allocate. `ptr` gives the samples to C code or `memcpy`.
  */
final class Channel(val ptr: Ptr[Float]) extends AnyVal:
  inline def apply(i: Int): Float = !(ptr + i)
  inline def update(i: Int, v: Float): Unit = !(ptr + i) = v
