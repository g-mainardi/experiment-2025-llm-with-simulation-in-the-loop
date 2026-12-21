# What does one step consume?

Write down what must be true after processing a prefix. A recursive definition can make the empty case and the next step clear. Then look for the corresponding library operation, as in lab 06.

A queue releases only its initial ready items. Filtering the whole queue would let a later item skip the first blocked one.

```scala
final case class Job(id: Int, ready: Boolean)
val queue = List(Job(1, true), Job(2, false), Job(3, true))
val (released, waiting) = queue.span(_.ready)
assert(released.map(_.id) == List(1))
assert(waiting.map(_.id) == List(2, 3))
```

Use partition when every item should be classified. Use collect for a partial transformation, flatMap when each item may produce several results, and find or exists for a search that can stop early.

For accumulation over all elements, give the empty result and update a single immutable value. The following balance cannot fall below zero after any step. Summing all changes and clamping once would change the result.

```scala
def remaining(changes: List[Int]): Int =
  changes.foldLeft(0)((balance, change) => (balance + change).max(0))

assert(remaining(Nil) == 0)
assert(remaining(List(-2, 3)) == 3)
assert(remaining(List(3, -2)) == 1)
```

Use a local @tailrec loop when the next input depends on the evolving state and no simple traversal fits. For a tree, first match its constructors and consider maximum depth before relying on recursion. Avoid repeated append to a linked list.

## Is the traversal itself part of the problem?

A right fold can build a list from its suffix without repeated append. Use the direct library operation in application code. Here the fold explains which side of the accumulator receives each value.

```scala
val names = List("Ada", "", "Bo")
val kept = names.foldRight(List.empty[String]) { (name, tail) =>
  if name.isEmpty then tail else name :: tail
}
assert(kept == names.filter(_.nonEmpty))
assert(kept == List("Ada", "Bo"))
```

For a recursive data type, express the result for each constructor. If the depth is unbounded, a work list can replace the call stack. Here a branch is an ordered choice, so the left child goes first. A full fold would visit the remaining alternatives even after a match.

```scala
enum Route:
  case Endpoint(id: Int)
  case Choice(first: Route, backup: Route)

import Route.*
@scala.annotation.tailrec
def available(todo: List[Route], open: Set[Int]): Option[Int] = todo match
  case Nil => None
  case Endpoint(id) :: rest =>
    if open.contains(id) then Some(id) else available(rest, open)
  case Choice(first, backup) :: rest => available(first :: backup :: rest, open)

val routes = List(Choice(Endpoint(2), Endpoint(1)))
assert(available(routes, Set(1, 2)) == Some(2))
assert(available(routes, Set.empty).isEmpty)
```

## PPS sources

- [Lab 06, p. 3](https://virtuale.unibo.it/mod/resource/view.php?id=2338927) and [OOFPList exercise](https://github.com/unibo-pps/pps-lab06/blob/580e6aeae9fa8be1ab1f666ee0eb89c79603dff5/src/main/scala/it/unibo/pps/ex1/OOFPList.scala) distinguish span and partition.
- [06, slide 12](https://virtuale.unibo.it/mod/resource/view.php?id=2337048) and [Folding.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u06/lists/Folding.scala) contrast left accumulation with right construction. [Lab 03 tests](https://github.com/unibo-pps/pps-lab03/blob/0155892d889ca6864d9d5ffba66269d2032c23fe/src/test/scala/it/unibo/pps/u03/SequenceTest.scala) give order and empty-input cases.
- [BTrees.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u03/BTrees.scala) illustrates structural recursion and short-circuit search.
- [Lab 02, p. 9](https://virtuale.unibo.it/mod/resource/view.php?id=2314324) compares ordinary recursion with tail recursion.
