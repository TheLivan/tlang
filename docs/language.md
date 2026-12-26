# Writing tlang

The compiler accepts one module per file. Start with [quantity.tl](../examples/quantity.tl) and the [CLI instructions](cli.md).

## Modules and constants

Use `import app.pricing` to call `pricing.tax(150)` or `import app.pricing.{tax}` to call `tax(150)`. Declarations are private by default. Mark each exported declaration and each user-defined type in its public signature with `pub`. Imports must be acyclic.

For [multi-module projects](cli.md#multi-module-projects), use dotted names such as `app.pricing`. A module with a single name such as `pricing` lives in Java's unnamed package and cannot be imported from a named package.

Module-level `let` bindings require an explicit type and a pure initializer. Constants can refer to later declarations. The compiler orders them by dependency, including references inside called functions. A cycle through any branch of an initializer or a called function produces `E109_CYCLIC_CONSTANT`. Functions can still call each other recursively.

## Functions and effects

A function declared with `fn` can only call pure functions. Use `io fn` for code that prints or calls another I/O function. Moving `io.println` into `describe` in the example triggers `E301_IMPURE_CALL`.

Parameters have explicit types. The last expression in a block supplies its value. Omitting the return type declares a `Unit` function. Use `pub` to make a declaration available to [Java callers](cli.md#calling-tlang-from-java).

Local `let` bindings are immutable. The compiler reports unused bindings and imports. Use `let _ = expr` to discard a value intentionally.

## Data and errors

Use records for named fields and enums for alternatives. The [pricing example](../tlang-cli/src/demo/billing/pricing.tl) models an order with either a fixed discount or full price.

- `Option[T]` holds `Some(value)` or `None`.
- `Result[T, E]` holds `Ok(value)` or `Err(error)`.
- `List[T]` is immutable. Write `[1, 2]` for a list of integers. An empty list needs a type from its context, as in `let names: List[Str] = []`.

Both `if` and `match` are expressions. A `match` must cover every case. To pass a failure back to the caller, use `?` in a function returning a compatible `Result` or `Option`.

```tlang
module checkout

import std.str

pub fn total(input: Str, price: Int) -> Result[Int, Str] {
  let count = str.parseInt(input)?
  if count < 0 { Err("Negative quantity") }
  else { Ok(count * price) }
}
```

Here `?` returns the parse error immediately. Only a successful parse reaches the quantity check.

## Lists and pipelines

The pipe operator passes the value on its left as the first argument of the next call. For example, `xs |> list.push(4)` means `list.push(xs, 4)`. Each step runs once, from left to right.

```tlang
module totals

import std.io
import std.list

io fn main() {
  let total = list.range(1, 4)
    |> list.push(4)
    |> list.sum()
  io.println("Total: ${total}")
}
```

This prints `Total: 10`. The range produces `[1, 2, 3]` and `push` returns a new list with `4` appended.

| Function | Behavior |
| --- | --- |
| `list.isEmpty(xs)`, `list.len(xs)` | Test for an empty list or count its elements. |
| `list.get(xs, i)` | Returns `Some(value)` at a zero-based index or `None` if the index is negative or out of bounds. |
| `list.push(xs, value)`, `list.concat(xs, ys)` | Append one element or join two lists of the same element type. Both preserve the original lists. |
| `list.map(xs, f)`, `list.filter(xs, pred)`, `list.fold(xs, init, f)` | Transform, filter, or reduce a list with pure `Fn` lambdas or function references. |
| `list.range(start, end)` | Builds an ascending list of integers up to but excluding `end`. The list is empty when `start >= end`. |
| `list.sum(xs)` | Adds integers with overflow checks. An empty list sums to zero. |

## Strings and output

Import `std.io` to call `io.println`. It accepts a `Str`. Use interpolation for other types, as in `io.println("Total: ${total}")`. String concatenation with `+` requires two strings.

Import `std.str` for the following pure functions.

| Function | Behavior |
| --- | --- |
| `str.len(s)` | Counts Unicode code points. |
| `str.isEmpty(s)`, `str.trim(s)` | Test for an empty string or strip surrounding whitespace. |
| `str.split(s, sep)` | Splits on a literal separator and preserves empty fields. An empty separator splits by code point. |
| `str.join(xs, sep)` | Joins a `List[Str]` with the given separator. |
| `str.startsWith(s, prefix)`, `str.endsWith(s, suffix)`, `str.contains(s, part)` | Test for a prefix, suffix or substring. |
| `str.parseInt(s)`, `str.parseFloat(s)` | Return a `Result` with a string error on invalid input. Both accept signed decimal numbers without surrounding whitespace. Floats can include an exponent and must be finite. |
| `str.fromInt(n)`, `str.fromFloat(x)` | Convert a number to a string. |

## Control flow and updates

Local mutable variables use `var` and can be updated with `=`. Loops (`for x in xs`, `while cond`), early `return`, and `panic("msg")` work inside both pure `fn` and `io fn`. Record fields stay immutable; update them with `rec with { field: value }`. Match arms also support boolean guards (`Some(n) if n > 0 -> n`), and guarded arms do not count toward exhaustiveness.

## Maps, sets and math

Import `std.map`, `std.set`, or `std.math` for immutable maps (`#{k: v}` / `Map[K, V]`), sets (`Set[T]`), and integer/float math (`abs`, `min`, `max`, `toFloat`, `toInt`, `divSafe`, `wrappingAdd`, `wrappingSub`, `wrappingMul`). Map keys and set elements must be `Hashable` (`Float` and `Map` are rejected with `E210_NOT_HASHABLE`).

`std.io` provides `println`, `print`, `readLine`, `readFile`, and `writeFile`, all marked `io fn`.

## Function contracts

Use `requires` to check a caller's inputs and `ensures` to check the returned value. Each condition ends with a newline. Inside `ensures`, `result` has the function's return type. Choose a different parameter name to avoid shadowing it.

```tlang
module inventory

pub fn remaining(stock: Int, sold: Int) -> Int
  requires stock >= 0
  requires sold >= 0 && sold <= stock
  ensures result >= 0 && result <= stock
{
  stock - sold
}

test "selling the last item" {
  assert remaining(1, 1) == 0
}
```

The compiler checks that each condition is a pure `Bool`, even on an `io fn`. An I/O call in a contract produces `E303_IMPURE_CONTRACT`. Conditions cannot exit the function with `return` or `?`.

The checks run at runtime, including when Java calls the function. Preconditions run before the body. Postconditions run on every normal return, including explicit `return` and `None` or `Err` propagated by `?`. A panic skips postconditions. A false condition raises `CONTRACT_VIOLATION`. Use `Option` or `Result` for expected failures that callers can handle.

## Tests and assertions

A [test](cli.md#running-tests) can call private functions in its module. Give each test a unique string literal name. Use `io test` for tests that call I/O functions.

```tlang
module shop.pricing

record Order { price: Int, quantity: Int }

fn total(order: Order) -> Int {
  order.price * order.quantity
}

test "calculates order total" {
  let order = Order { price: 100, quantity: 3 }
  assert total(order) == 300, "check the quantity"
}
```

`assert` takes a `Bool` and an optional `Str` message. Each operand is evaluated once. The message is evaluated only if the condition fails. Assertions also work in ordinary functions and stay active in builds. The compiler checks test bodies but emits them only for `tlang test`.

## Current limits

Calls into arbitrary Java code (`extern java`, planned for v0.2) are still pending. Lambdas (`Fn`/`IoFn`, up to 4 parameters, `list.map`/`filter`/`fold`) and user-defined generics (`record`, `enum`, `fn` with `[T]`) are supported.
