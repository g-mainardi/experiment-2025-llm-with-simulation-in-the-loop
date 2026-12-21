---
name: scala-functional-style
description: Write, refactor or review functional Scala 3 using UniBo PPS examples. Use for domain types, traversals, policy selection, fallible programs and effectful callbacks. Skip formatting-only changes.
license: MIT
---

# Functional Scala 3

For a refactor, identify the observable contract first. Check empty inputs, order, duplicate handling, failure details, evaluation timing and how many times effects run. Preserve the existing public API unless a change is requested. Follow the local Scala version, formatter and project constraints.

Start with the input and result types. Choose the simplest operation that expresses the relationship. Keep a direct conditional for a binary choice. Name an intermediate value when it explains a domain decision.

Use the section that matches the decision at hand.

- [Domain types](references/domain.md) covers mutually exclusive cases, validated values, exhaustive matching and companion extensions.
- [Functions and policies](references/functions.md) covers higher-order functions, currying, composition, type classes and contextual arguments.
- [Traversal](references/traversal.md) covers a prefix versus a partition, left and right folds, structural recursion and early termination.
- [Absence and errors](references/outcomes.md) covers fallback, exception boundaries, dependent steps and the difference between sequencing and enumerating.
- [State and effects](references/state.md) covers immutable transitions, callback ownership, delegation, deferred I/O and the timing of reads.

Use the standard library when it supplies the operation. Course implementations of lists, optional values and monads expose how they work. Introduce a new abstraction when the domain needs it. The worked examples are original adaptations. The source links are for provenance and further study. The notes work offline.

For a review, describe a specific consequence and the smallest correction. Leave clear, correct code alone. For a change, run the project's checks and exercise an input that distinguishes the new implementation from a plausible wrong one.
