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
