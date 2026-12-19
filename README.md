# tlang

tlang is an experimental JVM language for code written by AI agents and reviewed by people. It explores how explicit types, visible side effects and structured compiler diagnostics can make changes easier to review.

## Run a program

Use JDK 21 and the included Gradle wrapper.

```sh
./gradlew :tlang-cli:installDist
export PATH="$PWD/tlang-cli/build/install/tlang/bin:$PATH"
tlang run tlang-compiler/src/test/resources/helloworld.tl
```

The [sample](tlang-compiler/src/test/resources/helloworld.tl) prints `Hello, world!`. To try your own program, save this as `hello.tl` and run `tlang run hello.tl`.

```tlang
module hello

import std.io

io fn main() {
  io.println("Hello, world!")
}
```

`run` builds in a temporary directory and starts a separate JVM. The entry point is a parameterless `main()` returning `Unit`. It can be private or public. Arguments after `--` reach the Java launcher, but tlang has no API to read them yet. Use `tlang --help` for the available commands.

## Native CLI

The native executable runs `check` and `--help` without a JDK. To build it, keep JDK 21 available to Gradle and set `GRAALVM_HOME` to a [GraalVM Community 25](https://github.com/graalvm/graalvm-ce-builds/releases) JDK with Native Image. Install the C toolchain for your platform.

```sh
./gradlew :tlang-cli:nativeCompile
export PATH="$PWD/tlang-cli/build/native/nativeCompile:$PATH"
tlang check --json tlang-compiler/src/test/resources/helloworld.tl
./gradlew :tlang-cli:nativeCliTest
```

You can copy the resulting `tlang` executable to another directory on the same platform. It embeds the runtime JAR and extracts it temporarily for `build` and `run`. These commands need a JDK 21 or newer. The native CLI looks for `javac` and `java` in `$JAVA_HOME/bin` when set, otherwise on `PATH`. The JVM CLI uses the in-process Java compiler.

## Call tlang from Java

```sh
./gradlew demo
```

The demo builds [pricing.tl](tlang-cli/src/demo/billing/pricing.tl) and runs [Billing.java](tlang-cli/src/demo/Billing.java) with assertions enabled. It checks full price, discounts, invalid input and missing orders, then prints `Total = Ok[value=75]`.

```java
var order = new Order(100, new Discount.Fixed(25));
var total = pricing.total(order);
```

The module `billing.pricing` becomes a Java class named `pricing` in package `billing`. Public functions become static methods. Records and sealed interfaces are nested in the module class.

## Check and build a file

```sh
source_file=tlang-cli/src/demo/billing/pricing.tl
tlang check --json "$source_file"
tlang build "$source_file" -o build/billing
```

`check` runs the front end in memory. JSON diagnostics include a stable code, severity, file, span and any suggested edits. Coordinates start at one and exclude the end position. The CLI exits with 0 for success, 1 for compilation or I/O errors and 2 for invalid arguments.

`build` emits Java source under `sources/` in the output directory and compiles it with the JDK compiler targeting Java 21. The adjacent `.java.map.tsv` file maps generated statements to source spans. Stack traces still display Java locations. Java callers need the generated classes and the `tlang-runtime` JAR on their classpath.

## Current scope

The compiler supports one module per invocation, records, enums with positional payloads, typed functions, local `let` bindings, arithmetic, `if`, flat exhaustive `match`, immutable `List` literals, `Option`, `Result` and propagation with `?`. A pure `fn` cannot call an `io fn`.

Import `std.io` to print strings with `io.println`. Use interpolation to print other types. For example, `let n = 1` followed by `io.println("n = ${n}")` prints `n = 1`. String concatenation with `+` requires two strings.

Import `std.str` for pure string functions.

- `str.len` counts Unicode code points. `str.split` uses a literal separator and preserves empty fields. An empty separator splits by code point. Use `str.join` to combine a list of strings.
- `str.trim`, `str.isEmpty`, `str.startsWith`, `str.endsWith` and `str.contains` work on strings directly.
- `str.parseInt` and `str.parseFloat` return a `Result` with a string error on invalid input. Both accept signed decimal numbers without surrounding whitespace. Floats can include an exponent and must be finite. Use `str.fromInt` and `str.fromFloat` for the reverse conversion.

The [language guide](docs/TLANG_AGENTS_GUIDE.md) describes the proposed v0.1 language. Multi-module builds, user-defined generics, contracts and calls into arbitrary Java code are outside the current subset. The expression parser also recognizes pipelines, map literals and `with` updates. These cannot be compiled yet.

## Development

```sh
./gradlew spotlessApply  # Format Java with Google Java Format
./gradlew check          # Run the same checks as CI
```

All three modules compile with `--release 21 -Xlint:all -Werror`. The checks include Spotless, [PMD](config/pmd/ruleset.xml), JUnit and the Java interop demo. CI runs on Linux and macOS. The Linux job also runs the CLI tests against the native executable.

## License

[MIT](LICENSE)
