package scalaplugin

/** Allocation-free versions of common `Array` operations, for the audio thread. `import scalaplugin.*` brings them in,
  * and they take precedence over the standard `ArrayOps` ones, so idiomatic code stays real-time safe:
  *
  * {{{
  * for v <- voices do v.render(out)                // a while loop, no closure
  * val free = voices.findOrElse(_.isFree)(oldest)  // no Option
  * }}}
  *
  * They inline their function arguments, so a lambda that reads or writes local variables costs nothing either. A
  * guard in a `for` (`for v <- voices if v.active do`) goes through the standard `withFilter` and allocates: put the
  * condition in the body instead.
  */
extension [A](a: Array[A])
  inline def foreach(inline f: A => Unit): Unit =
    var i = 0
    while i < a.length do
      f(a(i))
      i += 1

  inline def exists(inline p: A => Boolean): Boolean = a.indexWhere(p) >= 0

  inline def forall(inline p: A => Boolean): Boolean = a.indexWhere(x => !p(x)) < 0

  inline def indexWhere(inline p: A => Boolean): Int =
    var i = 0
    while i < a.length && !p(a(i)) do i += 1
    if i < a.length then i else -1

  inline def count(inline p: A => Boolean): Int =
    var n = 0
    var i = 0
    while i < a.length do
      if p(a(i)) then n += 1
      i += 1
    n

  /** The first element where `p` holds, else `default` (evaluated only then). */
  inline def findOrElse(inline p: A => Boolean)(inline default: => A): A =
    val i = a.indexWhere(p)
    if i >= 0 then a(i) else default

  /** The element with the smallest `f`; the first one on ties. Throws on an empty array, like the standard one. */
  inline def minBy(inline f: A => Double): A =
    if a.length == 0 then throw UnsupportedOperationException("empty.minBy")
    var best = 0
    var bestValue = f(a(0))
    var i = 1
    while i < a.length do
      val v = f(a(i))
      if v < bestValue then
        best = i
        bestValue = v
      i += 1
    a(best)
