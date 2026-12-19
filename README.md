![tlang](docs/banner.svg)

tlang is an experimental JVM language for code written by AI agents and reviewed by people. It compiles individual files and [multi-module projects](docs/cli.md#multi-module-projects) to Java 21.

Only functions marked `io fn` can perform I/O. Here, `describe` handles both outcomes of parsing a number and `main` prints the result.

```tlang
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
```

## Try it

With JDK 21 installed, run the [example](examples/quantity.tl) from the repository root.

```sh
./gradlew :tlang-cli:installDist
export PATH="$PWD/tlang-cli/build/install/tlang/bin:$PATH"
tlang run examples/quantity.tl
tlang test examples/quantity.tl
```

`run` prints `Quantity: 42`. The [two tests](docs/cli.md#running-tests) cover valid and invalid input. Remove the `Err` arm and run `tlang check --json examples/quantity.tl` to see the missing case and a suggested edit.

[Language guide](docs/language.md) · [CLI and builds](docs/cli.md) · [Calling tlang from Java](docs/cli.md#calling-tlang-from-java) · [MIT license](LICENSE)
