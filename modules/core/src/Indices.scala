package scalaplugin

/** `0 until n` for the audio thread: a `for` over it compiles to a `while` loop, with no `Range` and no closure.
  *
  * {{{
  * for ch <- buffer.outChannels; i <- buffer.indices do
  *   buffer.out(ch)(i) *= gain
  * }}}
  */
opaque type Indices = Int

object Indices:
  inline def apply(n: Int): Indices = math.max(0, n)

  extension (n: Indices)
    inline def size: Int = n
    inline def isEmpty: Boolean = n == 0

    inline def foreach(inline f: Int => Unit): Unit =
      var i = 0
      while i < n do
        f(i)
        i += 1

    /** Whether `f` holds for every index; stops at the first that fails. */
    inline def forall(inline p: Int => Boolean): Boolean =
      var i = 0
      while i < n && p(i) do i += 1
      i == n

    /** The first index where `p` holds, or -1. */
    inline def indexWhere(inline p: Int => Boolean): Int =
      var i = 0
      while i < n && !p(i) do i += 1
      if i < n then i else -1

    /** Folds the indices from 0 up. */
    inline def foldLeft[B](z: B)(inline op: (B, Int) => B): B =
      var acc = z
      var i = 0
      while i < n do
        acc = op(acc, i)
        i += 1
      acc
