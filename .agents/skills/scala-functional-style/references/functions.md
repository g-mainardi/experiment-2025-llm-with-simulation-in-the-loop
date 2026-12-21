# What varies between calls?

If the traversal stays the same and only a decision changes, pass that decision as a function. Put the stable input first when partial application gives a useful name to the remaining operation. Here, trimming precedes validation. Swapping the order would accept a whitespace-only label.

```scala
def longEnough(min: Int)(value: String): Boolean = value.length >= min

val clean: String => String = _.trim
val valid = clean.andThen(longEnough(1))
assert(List("", " ", " x ").filter(valid) == List(" x "))
```

A predicate decides which original elements remain. To return cleaned labels, use `labels.map(clean).filter(longEnough(1))`. Keep the transformation order explicit if one function can fail or perform I/O.

## When the type selects the operation

Use a type class when a generic algorithm needs a capability with a natural instance for each type. First look for a standard capability such as `Ordering`. Use a context bound when the implementation just passes the evidence on. Name a `using` parameter when calling its methods.

```scala
final case class Revision(number: Int)
given byNumber: Ordering[Revision] = Ordering.by[Revision, Int](_.number)

def newest[A: Ordering](values: List[A]): Option[A] = values.maxOption
def later[A](a: A, b: A)(using order: Ordering[A]): A =
  if order.gteq(a, b) then a else b

val revisions = List(Revision(2), Revision(1))
assert(newest(revisions).contains(Revision(2)))
assert(newest(List.empty[Revision]).isEmpty)
assert(later(Revision(1), Revision(2))(using byNumber.reverse) == Revision(1))
```

If several policies are equally plausible, make the choice visible at the call site. A function parameter is usually enough for a one-off policy. Reserve a new type class for operations that recur across unrelated types.

## PPS sources

- [02, slides 23–24 and 32–33](https://virtuale.unibo.it/mod/resource/view.php?id=2311287), [HigherOrderFunctions.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u02/HigherOrderFunctions.scala) and [Currying.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u02/Currying.scala) cover composition and partial application.
- [04, slides 21–30](https://virtuale.unibo.it/mod/resource/view.php?id=2323400), [TypeClasses.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u04/typeclasses/TypeClasses.scala) and [Showable.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u04/typeclasses/Showable.scala) show contextual selection and multiple implementations for the same type.
