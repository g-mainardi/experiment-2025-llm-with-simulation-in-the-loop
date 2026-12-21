# Which values can exist?

Use an enum when the data carried by a value depends on its case. A record with a status string and optional fields can admit a failed result without a reason. A product type is enough when all fields coexist. If an external format allows inconsistent combinations, validate it at the boundary and preserve its wire format.

```scala
enum Delivery:
  case Sent(receipt: String)
  case Rejected(reason: String)

object Delivery:
  extension (delivery: Delivery)
    def message: String = delivery match
      case Sent(id)      => s"Receipt $id"
      case Rejected(why) => s"Rejected because $why"

assert(Delivery.Sent("A").message == "Receipt A")
assert(Delivery.Rejected("full").message == "Rejected because full")
```

Prefer an exhaustive match for a closed set of alternatives. For a single primitive with an invariant, an opaque type can restrict construction while leaving its representation private. Use an ordinary parameter when there is no distinct concept to protect.

## Does the invariant belong to a value?

Expose a checked constructor for a value whose representation could otherwise be confused with another quantity. The type stays distinct outside its defining object. Use the application's existing error channel when callers need to know why validation failed.

```scala
object Ports:
  opaque type Port = Int
  def from(n: Int): Option[Port] = Option.when(n >= 1 && n <= 65535)(n)
  extension (p: Port) def render: String = p.toString

import Ports.*
assert(from(0).isEmpty)
assert(from(65535).map(_.render).contains("65535"))
assert(from(65536).isEmpty)
```

## PPS sources

- [02, slides 38–40](https://virtuale.unibo.it/mod/resource/view.php?id=2311287) and [AlgebraicDataTypes.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u02/AlgebraicDataTypes.scala) show sum types and case-specific data.
- [04, slides 5–6](https://virtuale.unibo.it/mod/resource/view.php?id=2323400) and [EuroADT.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u04/adts/EuroADT.scala) illustrate the opaque representation. Choose validation and failure reporting for the target API.
- [07, slides 33–36](https://virtuale.unibo.it/mod/resource/view.php?id=2351103) and [OOPFPLists.scala](https://github.com/mviroli/mviroli-public-pps25-code-scala/blob/d8c55bdcd73f25d34d3f9b653706e54e5b7e893a/src/main/scala/u07/extensions/OOPFPLists.scala) place operations in a companion.
- [03, slides 42–44](https://virtuale.unibo.it/mod/resource/view.php?id=2318395) show how extension methods keep the representation separate from the operations.
