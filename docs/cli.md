# Using the tlang CLI

Run these commands from the repository root with JDK 21 installed. The Gradle wrapper builds the CLI and its dependencies. The `PATH` change lasts for the current shell session.

```sh
./gradlew :tlang-cli:installDist
export PATH="$PWD/tlang-cli/build/install/tlang/bin:$PATH"
tlang --help
```

## Check, run and build

```sh
tlang check --json examples/quantity.tl
tlang run examples/quantity.tl
tlang build examples/quantity.tl -o build/quantity
```

**Check** parses and type-checks a file or directory in memory. Omit `--json` for human-readable errors. JSON diagnostics include a stable code, severity, file, span and any suggested edits. Lines and columns start at one. The end position is exclusive.

**Run** builds in a temporary directory and starts a separate JVM. The entry point is a parameterless `main()` returning `Unit`. It can be private or public. Arguments after `--` reach the Java launcher, but tlang has no API to read them yet.

**Build** writes Java 21 classes to the output directory, which defaults to `build/tlang`. Generated Java files live under `sources/`. Each adjacent `.java.map.tsv` file maps generated statements to source spans. Stack traces still display Java locations.

The CLI exits with 0 for success, 1 for compilation or I/O errors and 2 for invalid arguments. A launched program can also return its own exit code.

## Running tests

```sh
tlang test examples/quantity.tl
tlang test --json --filter "invalid input" examples/quantity.tl
```

Pass a file or a source directory. No `main` is required. The optional filter matches a case-sensitive substring of `module::test name`. The compiler checks the whole input before the runner selects tests.

Pure tests run in parallel. Then `io test` blocks run one at a time in module and line order. A failed assertion or panic fails that test and the remaining tests continue. Exit code 1 indicates a failed test or a compilation error.

With `--json`, stdout contains one report with `ok`, `durationMs`, `passed`, `failed` and `failures`. Test output goes to stderr. A compilation error produces the same diagnostic report as `check --json`. A filter that matches nothing gives zero passed and zero failed.

For a failed comparison, inspect `expression`, `left` and `right`. Failed equality checks also report the first difference in `diff`. For example, when two `Some(Account { ... })` values differ in their balance, `diff.path` is `Some.value.balance`.

A failed [function contract](language.md#function-contracts) reports `kind` as `CONTRACT_VIOLATION`. The `file`, `line` and `expression` identify the failing clause. The `message` distinguishes a precondition from a postcondition.

## Multi-module projects

Pass the source root to check, build or run all `.tl` files below it. Module names must match paths relative to that root. For example, `src/app/pricing.tl` declares `module app.pricing`.

Save this module as `src/app/pricing.tl`.

```tlang
module app.pricing

let rate: Int = 20
pub fn tax(amount: Int) -> Int { amount * rate / 100 }
```

Save the entry point as `src/app/main.tl`.

```tlang
module app.main

import app.pricing
import std.io

io fn main() {
  io.println("Tax: ${pricing.tax(150)}")
}
```

```sh
tlang check --json src
tlang build src -o build/app
tlang run src
```

This prints `Tax: 30`. A directory build can contain several entry points. Running a directory requires exactly one parameterless `main()` returning `Unit`. Passing a single file skips directory discovery, so imports from other source files require the directory form.

## Calling tlang from Java

```sh
./gradlew demo
```

The demo compiles [pricing.tl](../tlang-cli/src/demo/billing/pricing.tl) and runs [Billing.java](../tlang-cli/src/demo/Billing.java) with assertions enabled. It checks full price, discounts, invalid input and missing orders, then prints `Total = Ok(75)`.

```java
var order = new Order(100, new Discount.Fixed(25));
var total = pricing.total(order);
```

The module `billing.pricing` becomes class `pricing` in package `billing`. Public functions become static methods. Records and sealed interfaces are nested in the module class. Java callers need the generated classes and the `tlang-runtime` JAR on their classpath.

## Native CLI

The native executable runs `check` and `--help` without a JDK. To build it, keep JDK 21 available to Gradle, install the C toolchain for your platform and set `GRAALVM_HOME` to a [GraalVM Community 25](https://github.com/graalvm/graalvm-ce-builds/releases) JDK with Native Image.

```sh
./gradlew :tlang-cli:nativeCompile
export PATH="$PWD/tlang-cli/build/native/nativeCompile:$PATH"
tlang check --json examples/quantity.tl
./gradlew :tlang-cli:nativeCliTest
```

You can copy the executable to another directory on the same platform. It embeds the runtime JAR and extracts it temporarily for compilation. Tests run in a separate JVM. The `build`, `run` and `test` commands require JDK 21 or newer. The native CLI looks for `javac` and `java` in `$JAVA_HOME/bin` when set, otherwise on `PATH`. The JVM CLI uses the in-process Java compiler.

## Developing the compiler

```sh
./gradlew spotlessApply  # Format Java with Google Java Format
./gradlew check          # Run the JVM checks and Java interop demo
```

All three modules compile with `--release 21 -Xlint:all -Werror`. The checks include Spotless, [PMD](../config/pmd/ruleset.xml), JUnit and the Java interop demo. CI runs on Linux and macOS. The Linux job also runs the CLI tests against the native executable.
