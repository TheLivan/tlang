# `tlang` v0.1 — Language Guide for AI Agents

`tlang` is a small, strictly-typed, immutable-by-default JVM language. One file = one module (`module a.b.c` matches `src/a/b/c.tl`).

## 1. Anti-Hallucination Rules (Do NOT carry over Java/Python/Rust habits)

| Habit from other languages | Correct `tlang` idiom |
|---|---|
| `null` / `Optional` | `Option[T]` (`Some(x)` / `None`) |
| `try` / `catch` / `throw` | `Result[T, E]` (`Ok(x)` / `Err(e)`) + `?` operator |
| `class` / `extends` / `obj.method()` | `record` / `enum` + module functions + pipe `x \|> mod.fn(arg)` |
| Semicolons `;` | **Forbidden**; newlines end statements |
| `"Total: " + n` (implicit coercion) | Interpolation `"Total: ${n}"` (`+` is `Str + Str` only) |
| `Int + Float` | Explicit `math.toFloat(i) + f` |
| `xs[i]` / `map[k]` | `list.get(xs, i)` / `map.get(m, k)` (returns `Option`) |
| Global `var` / mutating fields | Immutable `record` + `rec with { field: val }`; `var` is local only |
| Capturing `var` inside lambda | **Forbidden**; capture `let` only, or use `for`/`while` |
| Shadowing local variable | **Forbidden** in same function (only `_` may repeat) |
| Unused import / param / return value | **Compile error**; discard explicitly with `let _ = expr`, prefix unused param `_name` |
| Empty map `{}` | `#{}` (empty list is `[]`; `{}` is always a block) |
| Calling I/O in `fn` or `requires`/`ensures` | Mark the caller `io fn` for I/O in its body. Contracts must always be pure |
| `Float` as `Map` key or `Set` element | **Forbidden** (`Float` is not `Hashable`) |

## 2. Syntax Quick Reference

```tlang
module app.billing

import std.io                    // qualified: io.println(...)
import std.list
import app.tax.{calcVat}         // direct import

pub let MAX_ITEMS: Int = 100     // module constant (explicit type required)

pub record Item { name: Str, price: Int }

pub enum Discount {
  None
  Percent(value: Int)
  Fixed { amount: Int, label: Str }
}

// Pure by default; explicit param & return types required on top-level fn
pub fn apply(price: Int, d: Discount) -> Result[Int, Str]
  requires price >= 0
  ensures match result {
    Ok(v) -> v >= 0
    Err(_) -> true
  }
{
  match d {                      // must be exhaustive
    Discount.None -> Ok(price)
    Discount.Percent(p) if p >= 0 && p <= 100 -> Ok(price - (price * p) / 100)
    Discount.Percent(p) -> Err("bad percent: ${p}")
    Discount.Fixed { amount, label: _ } -> Ok(if amount > price { 0 } else { price - amount })
  }
}

pub fn total(items: List[Item], d: Discount) -> Result[Int, Str] {
  var acc = 0                    // local mutable var allowed inside pure fn
  for it in items {
    acc = acc + it.price
  }
  let discounted = apply(acc, d)? // '?' propagates Err (or None for Option)
  Ok(discounted)
}

io fn main() {
  let items = [Item { name: "A", price: 500 }]
  let names = items |> list.map(fn(x) { x.name })
  io.println("names=${names}, total=${total(items, Discount.None)}")
}

test "apply percent" {           // pure test (parallel, deterministic)
  assert apply(100, Discount.Percent(20)) == Ok(80)
}

io test "can call io fn" {
  io.println("running io test")
  assert true
}
```

### Line Continuation & Syntax Rules
- Inside `(...)` or `[...]`: newlines ignored.
- Line ending with `{`, `#{`, `,`, `:`, `.`, `->`, `=`, `with`, or any binary operator continues on next line.
- Next line starting with `}`, `|>`, or `else` continues previous expression.
- Each `requires` or `ensures` ends with a newline. Both take pure `Bool` expressions without `return` or `?`. Only `ensures` binds `result`.
- `return expr` must start `expr` on the **same line** as `return`.
- Trailing commas are allowed in parameter/argument/collection/field lists.
- Top-level declarations are private by default; export with `pub`. Declaration order within a file does not matter. Cyclic imports are forbidden.

### Types & Operators
- Primitives: `Int` (64-bit, overflow panics), `Float` (64-bit), `Bool`, `Str`, `Unit`.
- Built-ins: `List[T]`, `Map[K, V]`, `Set[T]`, `Option[T]`, `Result[T, E]`, `Fn(A) -> B`, `IoFn(A) -> B`.
- Generics use square brackets `[T, E]`.
- Operators: `+ - * / % == != < <= > >= && || ! |> ?`. Structural `==` on all data types (not `Fn`).
- `if cond { a } else { b }` and `match` are expressions (last expression of a block is its value).
- `todo()` passes `tlang check` (warning), fails `tlang build`. `panic("msg")` aborts execution.

## 3. Core Stdlib (v0.1)
- `std.io` (`io fn`): `println(s)`, `print(s)`, `readLine() -> Result[Str, Str]`, `readFile(path) -> Result[Str, Str]`, `writeFile(path, content) -> Result[Unit, Str]`
- `std.list`: `isEmpty`, `len`, `get(xs, i) -> Option[T]`, `push(xs, v)`, `concat(a, b)`, `map(xs, Fn(A) -> B)`, `filter(xs, Fn(A) -> Bool)`, `fold(xs, init, Fn(B, A) -> B)`, `sum(xs: List[Int]) -> Int`, `range(start, endExcl) -> List[Int]`
- `std.map`: `empty`, `len`, `get(m, k) -> Option[V]`, `put(m, k, v)`, `remove(m, k)`, `containsKey(m, k)`, `keys(m) -> List[K]`, `values(m) -> List[V]`
- `std.set`: `empty`, `of(xs)`, `add(s, v)`, `remove(s, v)`, `contains(s, v)`, `len`, `toList(s) -> List[T]`
- `std.str`: `len`, `isEmpty`, `trim`, `split(s, sep)`, `join(xs, sep)`, `startsWith`, `endsWith`, `contains`, `parseInt(s) -> Result[Int, Str]`, `parseFloat(s) -> Result[Float, Str]`, `fromInt`, `fromFloat`
- `std.math`: `abs`, `min`, `max`, `toFloat`, `toInt`, `divSafe(a, b) -> Option[Int]`, `wrappingAdd`, `wrappingSub`, `wrappingMul`

## 4. Agent Workflow Loop
1. **Minimize context:** run `tlang outline --compact src/` for project overview, or `tlang slice <mod::sym> src/` for a declaration, its dependencies and direct tests. Add `--depth 1` for direct callees' bodies.
2. **Edit atomically:** send one complete declaration with the same name to `tlang replace <mod::sym> --stdin src/`. The command validates syntax and prints JSON.
3. **Verify fast (<200ms):** run `tlang check --json src/` and apply `suggestedFixes` until `ok: true`.
4. **Test with diffs:** run `tlang test --json src/` — inspect Power-Assert `left`/`right`/`diff` on failure.
5. **Finalize:** run `tlang fmt src/` and `tlang build src/` (verifies zero `todo()` and clean JVM build).
