# Who owns the state and when is it read?

If an API owns a mutable callback, isolate the update there. Represent related fields as one value. A pure step can return both the next state and the answer to give the caller. Use the same step for a batch and a callback if their semantics agree.

```scala
final case class Budget(left: Int):
  def attempt: (Budget, Boolean) =
    if left > 0 then (copy(left = left - 1), true)
    else (this, false)

val start = Budget(1)
val (next, accepted) = start.attempt
assert(start.left == 1 && accepted && next.left == 0)
assert(next.attempt == (next, false))
```

A single assignment in a callback still needs the original concurrency guarantees. Keep the lock or atomic update when callbacks may overlap. Add a general State abstraction only if composing several transitions justifies it.

## When a later read depends on an earlier write

Keep the read in the body that performs the effect. Moving it into an eager map before foreach takes every snapshot before the first update. In a for comprehension over a strict range, a value binding after a generator can also create such an intermediate map.

```scala
def runPasses(read: () => Int, process: Int => Unit): Unit =
  (1 to 3).foreach { _ =>
    val pending = read()
    process(pending)
  }

var trace = Vector.empty[Int]
runPasses(() => trace.size, n => trace = trace :+ n)
assert(trace == Vector(0, 1, 2))
```

The mutable trace belongs to the test. Here is the tempting rewrite and its actual result. The guard follows the alias. The strict range maps all three values before the first write, even on Scala 3.10.0.

```scala
var seen = Vector.empty[Int]
def snapshot(): List[Int] = List(seen.size)
for
  pass <- 1 to 3
  pending = snapshot()
  if pending.nonEmpty
do seen = seen ++ pending
assert(seen == Vector(0, 0, 0))
```

With the guard moved inside the body, the same alias gives three zeroes on 3.3.5 and increasing values on 3.10.0. [Better fors](https://docs.scala-lang.org/scala3/reference/other-new-features/better-fors.html) explains why an unguarded alias can avoid the intermediate map. For a read that must observe the previous pass, keep both the read and its check in the body. A single Either step cannot take snapshots across multiple iterations.

## Where does execution belong?

A state transition describes a function from an initial state to a new state and a result. In a sequence of transitions, feed the updated state into the next step. At an object boundary, let the object own that state and delegate the decision. Export only the operations callers should see. In particular, keep reset and mutation private when another component depends on the history.

If the project already uses an IO type, use its documented suspension and composition operations and run the program at its existing boundary. In plain Scala a thunk can separate building a command from executing it. Each call repeats the effect. A cached value would change that contract.

```scala
def command(read: () => String): () => String = () => read().trim

val input = Iterator(" first ", " second ")
val next = command(() => input.next())
assert(next() == "first")
assert(next() == "second")
```

Check the actual implementation before assuming a `flatMap` is lazy. In the lecture's small IO example it invokes the first action inside `flatMap`. Production effect libraries can have different execution semantics.

## PPS sources

- [04, slides 47–48](https://virtuale.unibo.it/mod/resource/view.php?id=2323400) and [States.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u04/monads/States.scala) use the pair in the order (state, result).
- [07, slides 36 and 50–51](https://virtuale.unibo.it/mod/resource/view.php?id=2351103) discuss stateful models and comprehension translation. [Comprehension.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u07/comprehension/Comprehension.scala) shows the pure version with several generators.
- [04, slides 44–45](https://virtuale.unibo.it/mod/resource/view.php?id=2323400) and [IOs.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u04/monads/IOs.scala) illustrate the difference between representing a computation and executing it.
- [05, slide 17](https://virtuale.unibo.it/mod/resource/view.php?id=2328856) and [IdiomaticLamp.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u05/IdiomaticLamp.scala) show private mutable state. [Exports.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u07/exports/Exports.scala) illustrates delegation.
