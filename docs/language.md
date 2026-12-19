# Writing tlang

The compiler accepts one module per file. Start with [quantity.tl](../examples/quantity.tl) and the [CLI instructions](cli.md).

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

## Current limits

The [v0.1 proposal for agents](TLANG_AGENTS_GUIDE.md) includes planned features and commands. The compiler currently supports flat match patterns and imports from `std.io` and `std.str`. Multi-module builds, user-defined generics, contracts and calls into arbitrary Java code are still pending. The parser recognizes pipelines, map literals and `with` updates, but the compiler cannot build them yet.
