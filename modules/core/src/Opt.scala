package scalaplugin

/** An optional `Double` that never allocates (NaN means empty), for values the host may not provide on the audio
  * thread. Reads like an `Option`:
  *
  * {{{
  * val bpm = transport.tempo.getOrElse(120)
  * for ppq <- transport.ppqPosition do ...
  * }}}
  */
opaque type OptDouble = Double

object OptDouble:
  inline def empty: OptDouble = Double.NaN

  /** `NaN` is empty. */
  inline def apply(d: Double): OptDouble = d

  extension (o: OptDouble)
    inline def isEmpty: Boolean = java.lang.Double.isNaN(o)
    inline def isDefined: Boolean = !o.isEmpty
    inline def get: Double = if o.isEmpty then throw java.util.NoSuchElementException("OptDouble.empty.get") else o
    inline def getOrElse(inline default: Double): Double = if o.isEmpty then default else o
    inline def foreach(inline f: Double => Unit): Unit = if !o.isEmpty then f(o)
    inline def map(inline f: Double => Double): OptDouble = if o.isEmpty then o else f(o)
    inline def fold[B](inline ifEmpty: B)(inline f: Double => B): B = if o.isEmpty then ifEmpty else f(o)
    inline def exists(inline p: Double => Boolean): Boolean = !o.isEmpty && p(o)
    def toOption: Option[Double] = if o.isEmpty then None else Some(o)

/** An optional `Long` that never allocates (`Long.MinValue` means empty). See [[OptDouble]]. */
opaque type OptLong = Long

object OptLong:
  inline def empty: OptLong = Long.MinValue

  /** `Long.MinValue` is empty. */
  inline def apply(l: Long): OptLong = l

  extension (o: OptLong)
    inline def isEmpty: Boolean = o == Long.MinValue
    inline def isDefined: Boolean = o != Long.MinValue
    inline def get: Long = if o.isEmpty then throw java.util.NoSuchElementException("OptLong.empty.get") else o
    inline def getOrElse(inline default: Long): Long = if o.isEmpty then default else o
    inline def foreach(inline f: Long => Unit): Unit = if !o.isEmpty then f(o)
    inline def map(inline f: Long => Long): OptLong = if o.isEmpty then o else f(o)
    inline def fold[B](inline ifEmpty: B)(inline f: Long => B): B = if o.isEmpty then ifEmpty else f(o)
    inline def exists(inline p: Long => Boolean): Boolean = !o.isEmpty && p(o)
    def toOption: Option[Long] = if o.isEmpty then None else Some(o)
