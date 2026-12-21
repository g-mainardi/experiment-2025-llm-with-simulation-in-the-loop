# What does failure mean to the caller?

Use Option when absence fully describes the outcome. Transform a present value with map, keep a value satisfying a predicate with filter, and use flatMap for a dependent optional result. Keep the fallback lazy. A missing entry and a malformed entry may require different responses.

```scala
def preferred(primary: Option[String], backup: => Option[String]): Option[String] =
  primary.orElse(backup)

assert(preferred(Some("A"), sys.error("unexpected lookup")) == Some("A"))
assert(preferred(None, Some("B")) == Some("B"))
assert(preferred(None, None).isEmpty)
```

When the caller needs a reason, preserve it. This adaptation uses the standard Either to stop at the first error. Retain the existing error type and the exact boundary where exceptions are handled in a refactor.

```scala
def quantity(raw: Option[String]): Either[String, Int] =
  for
    text <- raw.toRight("missing")
    n <- text.toIntOption.toRight("invalid integer")
    valid <- Either.cond(n > 0, n, "must be positive")
  yield valid

assert(quantity(None) == Left("missing"))
assert(quantity(Some("x")) == Left("invalid integer"))
assert(quantity(Some("0")) == Left("must be positive"))
assert(quantity(Some("2")) == Right(2))
```

Read each generator in terms of its type. Two dependent optional steps yield at most one result. Two independent lists in the same comprehension enumerate pairs. Use zip if positions must correspond, and check lengths if discarding unmatched items would be wrong.

## Does the boundary throw?

Use `Try` when a non-fatal exception is the expected failure channel and the caller needs the cause. Scope it to the throwing operation. If only a specific exception is recoverable, match that exception explicitly. A broad wrapper around an entire pipeline can silently change which failures escape.

```scala
import scala.util.Try

def parseDate(text: String): Try[java.time.LocalDate] =
  Try(java.time.LocalDate.parse(text))

assert(parseDate("2024-02-29").map(_.getDayOfMonth).toOption.contains(29))
assert(parseDate("2025-02-29").failed.toOption.exists {
  case _: java.time.format.DateTimeParseException => true
  case _ => false
})
```

## PPS sources

- [06, slide 30](https://virtuale.unibo.it/mod/resource/view.php?id=2337048) and [UseOption.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u06/collections/UseOption.scala) show optional transformations.
- [04, slides 35 and 40–43](https://virtuale.unibo.it/mod/resource/view.php?id=2323400) and [Motivation.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u04/monads/Motivation.scala) contrast optional computations and combinations. The error strings and Either example above are original applications.
- [Lab 04](https://virtuale.unibo.it/mod/resource/view.php?id=2329889) and the [Try exercise](https://github.com/unibo-pps/pps-lab04/blob/6e5dfe22ecff263e5abd932892a9529d63cbfd48/src/main/scala/it/unibo/pps/tasks/monads/Ex6TryModel.scala) specify propagation of the first exception. The exercise is a template. This example uses the standard library.
