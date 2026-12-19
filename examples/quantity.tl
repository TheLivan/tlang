module quantity

import std.io
import std.str

fn describe(input: Str) -> Str {
  match str.parseInt(input) {
    Ok(n) -> "Quantity: ${n}"
    Err(_) -> "Expected a whole number"
  }
}

io fn main() {
  io.println(describe("42"))
}

test "describes a quantity" {
  assert describe("42") == "Quantity: 42"
}

test "rejects invalid input" {
  assert describe("many") == "Expected a whole number"
}
