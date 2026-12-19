# tlang

tlang is an experimental JVM language for code written by AI agents and reviewed by people. Its design explores how explicit types, visible side effects and structured compiler diagnostics can make changes easier to review.

## Current status

The compiler parses a single arithmetic expression and returns a syntax tree with source spans and diagnostics. It supports integer and decimal literals, parentheses, unary minus and the binary operators `+`, `-`, `*`, `/` and `%`.

The [language guide](docs/TLANG_AGENTS_GUIDE.md) describes the proposed v0.1 language. Full modules, type checking and Java code generation are still in development. The runtime and CLI modules currently contain build configuration only.

## Build and test

Use JDK 21 and the included Gradle wrapper.

```sh
./gradlew check
```

## Try the parser

After building, start JShell from the project root.

```sh
jshell --class-path tlang-compiler/build/classes/java/main
```

```java
import com.thelivan.tlang.parser.Parser;

Parser.parse("1 + 2 * 3").expression()
Parser.parse("1 + 2 )").diagnostics().getFirst()
```

The first expression groups the multiplication before the addition. The second reports `E004_SYNTAX_ERROR` at the extra closing parenthesis on line 1, column 7. Spans use one-based coordinates and exclude the end position.

## License

[MIT](LICENSE)
