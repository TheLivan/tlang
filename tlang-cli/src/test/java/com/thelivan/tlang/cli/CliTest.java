package com.thelivan.tlang.cli;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CliTest {
  @TempDir static Path logs;

  private static final String VALID_SOURCE = "module demo\npub fn answer() -> Int { 42 }\n";
  private static final String UNFORMATTED_SOURCE = "module demo\nfn  f( x:Int )->Int{x+1}";
  private static final String FORMATTED_SOURCE =
      "module demo\n\nfn f(x: Int) -> Int {\n  x + 1\n}\n";
  private static final String INVALID_LEXER_SOURCE =
      "module demo\npub fn answer() -> Int { 42; }\n";
  private static final String RATES_SOURCE =
      """
      module shop.rates
      pub fn vat(n: Int) -> Int { n + 444444 }
      """;
  private static final String INVENTORY_SOURCE =
      """
      module shop.inventory
      import std.io
      import shop.rates
      pub let DEFAULT_TAX: Int = 987654
      pub record Item { name: Str, price: Int }
      pub enum Tag {
        Fresh
        Clearance
      }
      pub fn total(item: Item, tag: Tag) -> Int
        requires item.price >= 0
        ensures result >= 0
      {
        let base = helper(item.price) + rates.vat(item.price)
        let extra = match tag {
          Tag.Fresh -> 1
          Tag.Clearance -> 2
        }
        base + extra + 111111
      }
      fn helper(n: Int) -> Int { n + 222222 }
      fn unrelated() -> Int { 333333 }
      pub io fn report(item: Item) {
        io.println("REPORT_BODY_ONLY ${item.name}")
      }
      test "total handles items" {
        assert total(Item { name: "x", price: 1 }, Tag.Fresh) + 555555 > 0
      }
      test "unrelated test" {
        assert unrelated() + 666666 > 0
      }
      """;

  private record RunResult(int exitCode, String stdout, String stderr) {}

  private static RunResult invoke(String... args) {
    return invokeWithStdin("", args);
  }

  private static RunResult invokeWithStdin(String stdin, String... args) {
    String executable = System.getProperty("tlang.executable");
    if (executable != null) {
      return assertDoesNotThrow(() -> invokeNative(executable, stdin, args));
    }
    var outBytes = new ByteArrayOutputStream();
    var errBytes = new ByteArrayOutputStream();
    try (var out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
        var err = new PrintStream(errBytes, true, StandardCharsets.UTF_8)) {
      var in = new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8));
      int code = Main.run(args, in, out, err);
      return new RunResult(
          code,
          outBytes.toString(StandardCharsets.UTF_8),
          errBytes.toString(StandardCharsets.UTF_8));
    }
  }

  private static RunResult invokeNative(String executable, String stdin, String... args)
      throws IOException, InterruptedException {
    var command = new ProcessBuilder(executable);
    command.command().addAll(List.of(args));
    if (args.length > 0 && (args[0].equals("run") || args[0].equals("test"))) {
      command.environment().put("JAVA_HOME", System.getProperty("java.home"));
    } else {
      command.environment().remove("JAVA_HOME");
      // Only build gets javac on PATH. Checks and help must work without any JDK.
      Path path =
          args.length > 0 && args[0].equals("build")
              ? Path.of(System.getProperty("java.home"), "bin")
              : logs;
      command.environment().put("PATH", path.toString());
    }
    Path stdout = Files.createTempFile(logs, "out", ".txt");
    Path stderr = Files.createTempFile(logs, "err", ".txt");
    Path input = Files.createTempFile(logs, "in", ".txt");
    Files.writeString(input, stdin, StandardCharsets.UTF_8);
    var process =
        command
            .redirectInput(input.toFile())
            .redirectOutput(stdout.toFile())
            .redirectError(stderr.toFile())
            .start();
    return new RunResult(process.waitFor(), Files.readString(stdout), Files.readString(stderr));
  }

  @Test
  void checkValidSourceSucceeds(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("demo.tl");
    Files.writeString(file, VALID_SOURCE, StandardCharsets.UTF_8);

    RunResult result = invoke("check", file.toString());

    assertEquals(Main.EXIT_OK, result.exitCode());
    assertEquals("", result.stdout());
    assertEquals("", result.stderr());
  }

  @Test
  void checkValidSourceJsonOutputsSpecSchema(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("demo.tl");
    Files.writeString(file, VALID_SOURCE, StandardCharsets.UTF_8);

    RunResult result = invoke("check", "--json", file.toString());

    assertEquals(Main.EXIT_OK, result.exitCode());
    assertEquals("", result.stderr());

    JsonObject root = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertEquals(Set.of("ok", "durationMs", "diagnostics"), root.keySet());
    assertTrue(root.get("ok").getAsBoolean());
    assertTrue(root.get("durationMs").getAsLong() >= 0L);
    assertEquals(0, root.getAsJsonArray("diagnostics").size());
  }

  @Test
  void checkInvalidLexerSyntaxReportsE003ToStderr(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("bad.tl");
    Files.writeString(file, INVALID_LEXER_SOURCE, StandardCharsets.UTF_8);

    RunResult result = invoke("check", file.toString());

    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stdout());
    assertTrue(result.stderr().contains("E003_SEMICOLON_FORBIDDEN"));
    assertTrue(result.stderr().contains(file.toString()));
    assertFalse(result.stderr().contains("\tat "));
  }

  @Test
  void checkInvalidLexerSyntaxJsonReportsE003(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("bad.tl");
    Files.writeString(file, INVALID_LEXER_SOURCE, StandardCharsets.UTF_8);

    RunResult result = invoke("check", "--json", file.toString());

    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stderr());

    JsonObject root = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertEquals(Set.of("ok", "durationMs", "diagnostics"), root.keySet());
    assertFalse(root.get("ok").getAsBoolean());
    assertTrue(root.get("durationMs").getAsLong() >= 0L);

    JsonArray diagnostics = root.getAsJsonArray("diagnostics");
    assertTrue(diagnostics.size() >= 1);

    JsonObject e003 = null;
    for (JsonElement element : diagnostics) {
      JsonObject diag = element.getAsJsonObject();
      if ("E003_SEMICOLON_FORBIDDEN".equals(diag.get("code").getAsString())) {
        e003 = diag;
        break;
      }
    }
    assertNotNull(e003, "Expected E003_SEMICOLON_FORBIDDEN in diagnostics: " + result.stdout());
    assertEquals(
        Set.of(
            "code",
            "severity",
            "file",
            "span",
            "message",
            "expected",
            "found",
            "candidates",
            "suggestedFixes"),
        e003.keySet());
    assertEquals("error", e003.get("severity").getAsString());
    assertEquals(file.toString(), e003.get("file").getAsString());
    assertEquals(";", e003.get("found").getAsString());

    JsonObject span = e003.getAsJsonObject("span");
    assertEquals(2, span.get("startLine").getAsInt());
    assertEquals(28, span.get("startCol").getAsInt());
    assertEquals(2, span.get("endLine").getAsInt());
    assertEquals(29, span.get("endCol").getAsInt());

    JsonArray fixes = e003.getAsJsonArray("suggestedFixes");
    assertFalse(fixes.isEmpty());
    JsonObject edit = fixes.get(0).getAsJsonObject().getAsJsonObject("edit");
    assertEquals("", edit.get("replacement").getAsString());
  }

  @Test
  void checkReportsEffectsAndMissingVariants(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("demo.tl");
    Files.writeString(
        file,
        """
        module demo
        import std.io
        fn log() { io.println("test") }
        fn value(v: Option[Int]) -> Int { match v { None -> 0 } }
        """);
    var result = invoke("check", "--json", file.toString());
    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stderr());
    var report = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertFalse(report.get("ok").getAsBoolean());
    var diagnostics = report.getAsJsonArray("diagnostics");
    assertEquals(2, diagnostics.size());
    var effect = diagnostics.get(0).getAsJsonObject();
    assertEquals("E301_IMPURE_CALL", effect.get("code").getAsString());
    assertEquals(12, effect.getAsJsonObject("span").get("startCol").getAsInt());
    assertEquals(30, effect.getAsJsonObject("span").get("endCol").getAsInt());
    var match = diagnostics.get(1).getAsJsonObject();
    assertEquals("E204_NON_EXHAUSTIVE_MATCH", match.get("code").getAsString());
    assertEquals(35, match.getAsJsonObject("span").get("startCol").getAsInt());
    assertEquals(56, match.getAsJsonObject("span").get("endCol").getAsInt());
    assertEquals("Some", match.getAsJsonArray("candidates").get(0).getAsString());
  }

  private static JsonObject testReport(RunResult result, int passed, int failed) {
    assertEquals(failed == 0 ? Main.EXIT_OK : Main.EXIT_ERROR, result.exitCode(), result.stderr());
    var report = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertEquals(Set.of("ok", "durationMs", "passed", "failed", "failures"), report.keySet());
    assertEquals(failed == 0, report.get("ok").getAsBoolean());
    assertTrue(report.get("durationMs").getAsLong() >= 0);
    assertEquals(passed, report.get("passed").getAsInt());
    assertEquals(failed, report.get("failed").getAsInt());
    assertEquals(failed, report.getAsJsonArray("failures").size());
    return report;
  }

  @Test
  void runsPassingTestsWithoutMain(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("pass.tl");
    Files.writeString(
        file,
        """
        module pass
        test "works without main" {
          var n = 0
          assert { n = n + 1
            n } == 1, panic("message should be lazy")
          assert n == 1
        }
        """);

    testReport(invoke("test", "--json", file.toString()), 1, 0);
  }

  @Test
  void reportsNestedPowerAssertDiffInJson(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("fail.tl");
    Files.writeString(
        file,
        """
        module fail
        import std.map
        record Account { name: Str, balance: Int, frozen: Bool }
        test "updates nested balance" {
          let accounts = map.put(#{}, "alice", Account { name: "alice", balance: 1000, frozen: false })
          assert map.get(accounts, "alice") == Some(Account { name: "alice", balance: 700, frozen: false })
        }
        """);

    RunResult result = invoke("test", "--json", file.toString());

    assertEquals("", result.stderr());
    var failure = testReport(result, 0, 1).getAsJsonArray("failures").get(0).getAsJsonObject();
    assertEquals(
        Set.of("test", "kind", "file", "line", "expression", "left", "right", "diff"),
        failure.keySet());
    assertEquals("fail::updates nested balance", failure.get("test").getAsString());
    assertEquals("ASSERTION_FAILED", failure.get("kind").getAsString());
    assertEquals(file.toString(), failure.get("file").getAsString());
    assertEquals(6, failure.get("line").getAsInt());
    assertEquals(
        "map.get(accounts, \"alice\") == "
            + "Some(Account { name: \"alice\", balance: 700, frozen: false })",
        failure.get("expression").getAsString());
    assertEquals(
        "Some(Account { name: \"alice\", balance: 1000, frozen: false })",
        failure.get("left").getAsString());
    assertEquals(
        "Some(Account { name: \"alice\", balance: 700, frozen: false })",
        failure.get("right").getAsString());
    JsonObject diff = failure.getAsJsonObject("diff");
    assertEquals(Set.of("path", "actual", "expected"), diff.keySet());
    assertEquals("Some.value.balance", diff.get("path").getAsString());
    assertEquals(1000L, diff.get("actual").getAsLong());
    assertEquals(700L, diff.get("expected").getAsLong());
  }

  @Test
  void filtersTestsBySubstringAcrossDirectory(@TempDir Path dir) throws IOException {
    Path suite = dir.resolve("suite");
    writeModule(
        suite,
        "alpha.tl",
        """
        module alpha
        test "keeps apple" { assert true }
        test "skips pear" { assert false }
        """);
    writeModule(
        suite,
        "beta.tl",
        """
        module beta
        test "keeps pineapple" { assert true }
        test "skips plum" { assert false }
        """);

    testReport(invoke("test", "--json", "--filter", "apple", suite.toString()), 2, 0);
  }

  @Test
  void ioTestPrintingDoesNotCorruptJson(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("noisy.tl");
    Files.writeString(
        file,
        """
        module noisy
        import std.io
        io test "prints without corrupting json" {
          io.println("noise from io test")
          assert true
        }
        """);

    RunResult result = invoke("test", "--json", file.toString());

    testReport(result, 1, 0);
    assertTrue(result.stderr().contains("noise from io test"));
  }

  @Test
  void reportsFailedContractsAtTheClauseIncludingEarlyExits(@TempDir Path dir) throws IOException {
    var file = dir.resolve("bounds.tl");
    Files.writeString(
        file,
        """
        module bounds
        fn bounded(n: Int) -> Int
          requires n >= 0
          requires n < 10
          ensures result >= 0
          ensures result < 10
        {
          if n == 0 { return -1 }
          n + 1
        }
        fn unwrap(x: Option[Int]) -> Option[Int]
          ensures result != None
        { Some(x?) }
        fn parse(x: Result[Int, Str]) -> Result[Int, Str]
          ensures match result {
            Ok(_) -> true
            Err(_) -> false
          }
        { Ok(x?) }
        test "pre" { let _ = bounded(10) }
        test "early" { let _ = bounded(0) }
        test "tail" { let _ = bounded(9) }
        test "none" { let _ = unwrap(None) }
        test "err" { let _ = parse(Err("bad")) }
        test "ok" { assert bounded(1) == 2 }
        """);
    var failures =
        testReport(invoke("test", "--json", file.toString()), 1, 5).getAsJsonArray("failures");
    int[] lines = {4, 5, 6, 12, 15};
    for (int i = 0; i < lines.length; i++) {
      var failure = failures.get(i).getAsJsonObject();
      assertEquals("CONTRACT_VIOLATION", failure.get("kind").getAsString());
      assertEquals(file.toString(), failure.get("file").getAsString());
      assertEquals(lines[i], failure.get("line").getAsInt());
      assertFalse(failure.has("left"));
      assertFalse(failure.has("right"));
    }
    assertEquals("n < 10", failures.get(0).getAsJsonObject().get("expression").getAsString());
    assertEquals(
        "Postcondition failed: result >= 0",
        failures.get(1).getAsJsonObject().get("message").getAsString());
    var human = invoke("test", "--filter", "bounds::pre", file.toString());
    assertEquals(Main.EXIT_ERROR, human.exitCode());
    assertTrue(human.stdout().contains("Precondition failed: n < 10"));
    assertFalse(human.stdout().contains("assert "));
  }

  @Test
  void catchesPanicsAndDivisionByZeroSoLaterTestsRun(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("crashes.tl");
    Files.writeString(
        file,
        """
        module crashes
        fn divide(a: Int, b: Int) -> Int { a / b }
        test "explicit panic" {
          panic("boom")
        }
        test "division by zero" {
          let _ = divide(10, 0)
          assert true
        }
        test "runs after panics" {
          assert true
        }
        """);

    RunResult result = invoke("test", "--json", file.toString());

    var failures = testReport(result, 1, 2).getAsJsonArray("failures");
    assertEquals(
        "crashes::explicit panic", failures.get(0).getAsJsonObject().get("test").getAsString());
    assertEquals(
        "crashes::division by zero", failures.get(1).getAsJsonObject().get("test").getAsString());
    assertEquals(2, failures.get(1).getAsJsonObject().get("line").getAsInt());
    for (var element : failures) {
      assertEquals("PANIC", element.getAsJsonObject().get("kind").getAsString());
    }
  }

  @Test
  void impurePureTestFailsWithSameE301AsCheck(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("bad.tl");
    Files.writeString(
        file,
        """
        module bad
        import std.io
        test "pure cannot print" {
          io.println("oops")
        }
        """);

    RunResult checkResult = invoke("check", "--json", file.toString());
    RunResult testResult = invoke("test", "--json", file.toString());

    assertEquals(Main.EXIT_ERROR, checkResult.exitCode());
    assertEquals(Main.EXIT_ERROR, testResult.exitCode());
    assertEquals("", checkResult.stderr());
    assertEquals("", testResult.stderr());
    JsonObject checkRoot = JsonParser.parseString(checkResult.stdout()).getAsJsonObject();
    JsonObject testRoot = JsonParser.parseString(testResult.stdout()).getAsJsonObject();
    assertFalse(testRoot.get("ok").getAsBoolean());
    JsonArray diagnostics = testRoot.getAsJsonArray("diagnostics");
    assertEquals(checkRoot.getAsJsonArray("diagnostics"), diagnostics);
    assertFalse(diagnostics.isEmpty());
    assertEquals(
        "E301_IMPURE_CALL", diagnostics.get(0).getAsJsonObject().get("code").getAsString());
  }

  @Test
  void humanReportShowsFailingTestAndCounts(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("human.tl");
    Files.writeString(
        file,
        """
        module human
        test "passes quietly" { assert true }
        test "fails visibly" { assert 1 == 2 }
        """);

    RunResult result = invoke("test", file.toString());

    assertEquals(Main.EXIT_ERROR, result.exitCode());
    String output = result.stdout() + result.stderr();
    assertTrue(output.contains("fails visibly"), output);
    assertTrue(output.contains("1 passed, 1 failed"), output);
  }

  @Test
  void locatesOverflowInImportedSourceAndReportsComparisonValues(@TempDir Path root)
      throws IOException {
    writeModule(
        root, "shop/pricing.tl", "module shop.pricing\npub fn inc(n: Int) -> Int { n + 1 }");
    writeModule(
        root,
        "shop/cart.tl",
        """
        module shop.cart
        import shop.pricing
        test "overflow" { let _ = pricing.inc(9223372036854775807) }
        test "comparison" { assert 10 >= 12, "too small" }
        """);
    var failures =
        testReport(invoke("test", "--json", root.toString()), 0, 2).getAsJsonArray("failures");
    var panic = failures.get(0).getAsJsonObject();
    assertEquals("PANIC", panic.get("kind").getAsString());
    assertEquals(root.resolve("shop/pricing.tl").toString(), panic.get("file").getAsString());
    assertEquals(2, panic.get("line").getAsInt());
    var comparison = failures.get(1).getAsJsonObject();
    assertEquals("too small", comparison.get("message").getAsString());
    assertEquals("10", comparison.get("left").getAsString());
    assertEquals("12", comparison.get("right").getAsString());
  }

  @Test
  void buildValidSourceWritesToExplicitOutputDir(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("demo.tl");
    Path outDir = tempDir.resolve("out");
    Files.writeString(file, VALID_SOURCE, StandardCharsets.UTF_8);

    RunResult result = invoke("build", file.toString(), "-o", outDir.toString());

    assertEquals(Main.EXIT_OK, result.exitCode());
    assertEquals("", result.stderr());
    assertTrue(Files.isRegularFile(outDir.resolve("demo.class")));
    assertTrue(Files.isRegularFile(outDir.resolve("sources/demo.java")));
    assertTrue(Files.isRegularFile(outDir.resolve("sources/demo.java.map.tsv")));
  }

  @Test
  void buildInvalidLexerSyntaxFailsWithE003(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("bad.tl");
    Path outDir = tempDir.resolve("out");
    Files.writeString(file, INVALID_LEXER_SOURCE, StandardCharsets.UTF_8);

    RunResult result = invoke("build", file.toString(), "-o", outDir.toString());

    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stdout());
    assertTrue(result.stderr().contains("E003_SEMICOLON_FORBIDDEN"));
    assertFalse(result.stderr().contains("\tat "));
  }

  @Test
  void acceptsFlexibleFlagOrder(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("demo.tl");
    Path dir = tempDir.resolve("custom out");
    Files.writeString(file, VALID_SOURCE);
    assertEquals(Main.EXIT_OK, invoke("build", "-o", dir.toString(), file.toString()).exitCode());
    assertTrue(Files.isRegularFile(dir.resolve("demo.class")));
    var result = invoke("check", file.toString(), "--json");
    assertTrue(JsonParser.parseString(result.stdout()).getAsJsonObject().get("ok").getAsBoolean());
  }

  @Test
  void showsHelpForEachCommand() {
    var root = invoke("--help");
    assertEquals(Main.EXIT_OK, root.exitCode());
    assertTrue(root.stdout().contains("Commands:"));
    for (String command :
        List.of("build", "check", "run", "test", "fmt", "outline", "slice", "replace")) {
      var result = invoke(command, "--help");
      assertEquals(Main.EXIT_OK, result.exitCode());
      assertTrue(result.stdout().contains("Usage: tlang " + command));
      assertEquals("", result.stderr());
      if (command.equals("fmt")) {
        assertTrue(result.stdout().contains("--check"));
      }
      if (command.equals("outline") || command.equals("slice")) {
        assertTrue(result.stdout().contains(command.equals("outline") ? "--compact" : "--depth"));
        assertTrue(result.stdout().contains("--json"));
      }
      if (command.equals("replace")) {
        assertTrue(result.stdout().contains("--stdin"));
      }
      if (command.equals("test")) {
        assertTrue(result.stdout().contains("--filter"));
        assertTrue(result.stdout().contains("--json"));
      }
    }
  }

  @Test
  void pipesEvaluateInputsOnceBeforeOtherArguments(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("pipeline.tl");
    Files.writeString(
        file,
        """
        module pipeline
        import std.io
        import std.str
        io fn log(n: Int) -> Int {
          io.println("${n}")
          n
        }
        fn subtract(a: Int, b: Int) -> Int { a - b }
        io fn main() {
          log(7)
            |> subtract(log(3))
            |> str.fromInt()
            |> io.println()
          let n: Result[Int, Str] = 42 |> Ok()
          io.println("${n}")
        }
        """);
    var result = invoke("run", file.toString());
    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals(List.of("7", "3", "4", "Ok(42)"), result.stdout().lines().toList());
  }

  @Test
  void runsListFunctionsAndPropagatesMissingItems(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("lists.tl");
    Files.writeString(
        file,
        """
        module lists
        import std.list
        import std.io
        fn second(xs: List[Int]) -> Option[Int] {
          let n = list.get(xs, 1)?
          Some(n * 2)
        }
        io fn main() {
          let xs = list.range(1, 4)
          let ys = xs |> list.push(4) |> list.concat([5])
          io.println("${xs} ${list.len(ys)} ${list.sum(ys)}")
          io.println("${second(ys)} ${second([])} ${list.isEmpty(xs)}")
          let names = list.push([], "Ada")
          let values: List[Option[Int]] = [] |> list.push(None) |> list.concat([Some(5)])
          io.println("${values}")
          io.println("${list.get(names, 0)} ${list.get(names, -1)}")
        }
        """);
    var result = invoke("run", file.toString());
    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals(
        List.of("[1, 2, 3] 5 15", "Some(4) None false", "[None, Some(5)]", "Some(Ada) None"),
        result.stdout().lines().toList());
  }

  @Test
  void runsStringFunctionsAndPropagatesParseErrors(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("strings.tl");
    Files.writeString(
        file,
        """
        module strings
        import std.str
        import std.io
        fn describe(s: Str) -> Result[Str, Str] {
          let n = str.parseInt(s)?
          Ok("value=${n + 1}")
        }
        io fn main() {
          let s = str.trim(" a.b. ")
          io.println(str.join(str.split(s, "."), "|"))
          io.println(str.join([str.fromInt(1), str.fromFloat(2.5)], ","))
          io.println("${str.len(s)} ${str.isEmpty(str.join([], ","))}")
          io.println("${str.startsWith(s, "a")} ${str.endsWith(s, ".")} ${str.contains(s, "x")}")
          io.println("${describe("41")} ${describe("bad")} ${str.parseFloat("0.5")}")
        }
        """);
    RunResult result = invoke("run", file.toString());
    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals(
        List.of(
            "a|b|", "1,2.5", "4 true", "true true false", "Ok(value=42) Err(Invalid Int) Ok(0.5)"),
        result.stdout().lines().toList());
  }

  @Test
  void interpolatesExpressionsOnceInOrder(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("hello.tl");
    Files.writeString(
        file,
        """
        module hello
        import std.io
        io fn log(s: Str) -> Str {
          io.println(s)
          s
        }
        pub io fn main() {
          let n = 1
          io.println("\\$${n}${n + 1} ${true} ${"inner=${n}"}")
          io.println("${log("a")}${log("b")}")
        }
        """);
    RunResult result = invoke("run", file.toString());
    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals(List.of("$12 true inner=1", "a", "b", "ab"), result.stdout().lines().toList());
  }

  @Test
  void runsPrivateMainInQualifiedModule(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("hello world.tl");
    Files.writeString(
        file,
        """
        module example.hello
        import std.io
        io fn main() {
          io.println("Привет, мир!")
        }
        """);
    var result = invoke("run", file.toString(), "--", "--help", "--", "@literal", "a b");
    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals("Привет, мир!" + System.lineSeparator(), result.stdout());
    assertEquals("", result.stderr());
    assertEquals(Main.EXIT_OK, invoke("run", file.toString(), "--").exitCode());
    try (var files = Files.list(dir)) {
      assertEquals(List.of(file), files.toList());
    }
  }

  @Test
  void runNeverReusesAStaleClass(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("main.tl");
    Files.writeString(file, "module hello\nimport std.io\npub io fn main() { io.println(\"ok\") }");
    var ok = invoke("run", file.toString());
    assertEquals(Main.EXIT_OK, ok.exitCode(), ok.stderr());
    assertEquals("ok" + System.lineSeparator(), ok.stdout());
    Files.writeString(file, "module hello\nimport std.io\nfn main() { io.println(\"oops\") }");
    var invalid = invoke("run", file.toString());
    assertEquals(Main.EXIT_ERROR, invalid.exitCode());
    assertTrue(invalid.stderr().contains("E301_IMPURE_CALL"));
    assertEquals("", invalid.stdout());
    Files.writeString(file, "module hello\nfn main() { todo() }");
    assertTrue(invoke("run", file.toString()).stderr().contains("E401_TODO_IN_BUILD"));
  }

  @Test
  void rejectsAbsentOrIncompatibleEntryPoint(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("demo.tl");
    for (String source :
        List.of(
            VALID_SOURCE,
            "module demo\nfn main(_x: Int) {}",
            "module demo\nfn main() -> Int { 42 }")) {
      Files.writeString(file, source);
      var result = invoke("run", file.toString());
      assertEquals(Main.EXIT_ERROR, result.exitCode());
      assertTrue(result.stderr().contains("fn main()"), result.stderr());
      assertEquals("", result.stdout());
    }
  }

  static Stream<List<String>> invalidUsageCases() {
    return Stream.of(
        List.of(),
        List.of("unknown", "demo.tl"),
        List.of("run"),
        List.of("run", "demo.tl", "extra"),
        List.of("run", "demo.tl", "extra", "--", "a"),
        List.of("run", "--", "demo.tl", "extra"),
        List.of("run", "--json", "demo.tl"),
        List.of("outline"),
        List.of("slice"),
        List.of("slice", "demo::f"),
        List.of("slice", "demo::f", "--depth", "-1", "demo.tl"),
        List.of("slice", "demo", "demo.tl"),
        List.of("slice", "::f", "demo.tl"),
        List.of("slice", "demo::", "demo.tl"),
        List.of("check"),
        List.of("check", "--json"),
        List.of("check", "--unknown", "demo.tl"),
        List.of("check", "--json", "--json", "demo.tl"),
        List.of("check", "a.tl", "b.tl"),
        List.of("build"),
        List.of("build", "-o", "out"),
        List.of("build", "demo.tl", "-o"),
        List.of("build", "demo.tl", "-o", "a", "-o", "b"),
        List.of("build", "--json", "demo.tl"),
        List.of("build", "a.tl", "b.tl"),
        List.of("test"),
        List.of("test", "--json"),
        List.of("test", "--filter", "x"),
        List.of("test", "--filter"),
        List.of("test", "--unknown", "demo.tl"),
        List.of("test", "--json", "--json", "demo.tl"),
        List.of("test", "a.tl", "b.tl"),
        List.of("replace"),
        List.of("replace", "demo::answer", "demo.tl"),
        List.of("replace", "demo", "--stdin", "demo.tl"),
        List.of("replace", "demo::answer", "--stdin"),
        List.of("replace", "demo::answer", "--stdin", "a.tl", "b.tl"),
        List.of("fmt"),
        List.of("fmt", "--check"),
        List.of("fmt", "--unknown", "demo.tl"),
        List.of("fmt", "a.tl", "b.tl"));
  }

  @ParameterizedTest
  @MethodSource("invalidUsageCases")
  void invalidUsageReturnsUsageExitCodeWithoutStackTrace(List<String> args) {
    RunResult result = invoke(args.toArray(String[]::new));

    assertEquals(Main.EXIT_USAGE, result.exitCode());
    assertEquals("", result.stdout());
    assertTrue(result.stderr().contains("error:"));
    assertTrue(result.stderr().contains("Usage:"));
    assertFalse(result.stderr().contains("\tat "));
    assertFalse(result.stderr().contains("Exception"));
  }

  @Test
  void missingSourceFileReportsCleanIoError(@TempDir Path tempDir) {
    String missing = tempDir.resolve("missing.tl").toString();

    for (String[] args :
        new String[][] {
          {"check", missing},
          {"check", "--json", missing},
          {"build", missing}
        }) {
      RunResult result = invoke(args);
      assertEquals(Main.EXIT_ERROR, result.exitCode());
      assertEquals("", result.stdout());
      assertTrue(result.stderr().contains("file not found"));
      assertFalse(result.stderr().contains("\tat "));
      assertFalse(result.stderr().contains("Exception"));
    }
  }

  @Test
  void directoryAsSourceReportsCleanIoError(@TempDir Path tempDir) {
    RunResult result = invoke("check", tempDir.toString());

    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stdout());
    assertTrue(result.stderr().contains("directory"));
    assertTrue(result.stderr().contains("no .tl"));
    assertFalse(result.stderr().contains("\tat "));
  }

  private static void writeModule(Path root, String relative, String source) throws IOException {
    Path file = root.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, source, StandardCharsets.UTF_8);
  }

  private static void writeMultiModuleProject(Path root) throws IOException {
    writeModule(
        root,
        "app/tax.tl",
        """
        module app.tax
        pub let RATE: Int = 20
        pub fn calcVat(amount: Int) -> Int { amount * RATE / 100 }
        """);
    writeModule(
        root,
        "app/main.tl",
        """
        module app.main
        import std.io
        import app.tax
        import app.tax.{calcVat}
        io fn main() {
          io.println("${calcVat(100)} ${tax.RATE}")
        }
        """);
  }

  @Test
  void checkJsonOnMultiModuleDirectory(@TempDir Path dir) throws IOException {
    writeMultiModuleProject(dir);

    RunResult result = invoke("check", "--json", dir.toString());

    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals("", result.stderr());
    JsonObject root = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertTrue(root.get("ok").getAsBoolean());
    assertEquals(0, root.getAsJsonArray("diagnostics").size());
  }

  @Test
  void runsEscapedMainClassAndRejectsAmbiguousEntryPoints(@TempDir Path dir) throws IOException {
    writeModule(
        dir,
        "tlang/main.tl",
        "module tlang.main\nimport std.io\nio fn main() { io.println(\"ok\") }");
    var single = invoke("run", dir.toString());
    assertEquals(Main.EXIT_OK, single.exitCode(), single.stderr());
    assertEquals("ok" + System.lineSeparator(), single.stdout());

    writeModule(dir, "app/other.tl", "module app.other\nfn main() {}");
    var ambiguous = invoke("run", dir.toString());
    assertEquals(Main.EXIT_ERROR, ambiguous.exitCode());
    assertTrue(ambiguous.stderr().contains("Multiple main functions"));
    var build = invoke("build", dir.toString(), "-o", dir.resolve("out").toString());
    assertEquals(Main.EXIT_OK, build.exitCode(), build.stderr());
  }

  @Test
  void invalidImportedResultProducesJsonInsteadOfAnException(@TempDir Path dir) throws IOException {
    writeModule(dir, "lib.tl", "module lib\npub fn get() -> Result { 1 }");
    writeModule(
        dir, "main.tl", "module main\nimport lib\nfn f() -> Int { match lib.get() { _ -> 1 } }");
    var result = invoke("check", "--json", dir.toString());
    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stderr());
    var json = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertFalse(json.get("ok").getAsBoolean());
    var error = json.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
    assertEquals("E203_WRONG_ARITY", error.get("code").getAsString());
    assertEquals(2, error.getAsJsonObject("span").get("startLine").getAsInt());
    assertEquals(17, error.getAsJsonObject("span").get("startCol").getAsInt());
  }

  @Test
  void buildDirectoryWritesAllModules(@TempDir Path dir) throws IOException {
    writeMultiModuleProject(dir);
    Path outDir = dir.resolve("out");

    RunResult result = invoke("build", dir.toString(), "-o", outDir.toString());

    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals("", result.stderr());
    assertTrue(Files.isRegularFile(outDir.resolve("sources/app/tax.java")));
    assertTrue(Files.isRegularFile(outDir.resolve("sources/app/tax.java.map.tsv")));
    assertTrue(Files.isRegularFile(outDir.resolve("sources/app/main.java")));
    assertTrue(Files.isRegularFile(outDir.resolve("sources/app/main.java.map.tsv")));
    assertTrue(Files.isRegularFile(outDir.resolve("app/tax.class")));
    assertTrue(Files.isRegularFile(outDir.resolve("app/main.class")));
  }

  @Test
  void runMultiModuleDirectory(@TempDir Path dir) throws IOException {
    writeMultiModuleProject(dir);

    RunResult result = invoke("run", dir.toString());

    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals("20 20" + System.lineSeparator(), result.stdout());
  }

  @Test
  void buildIoFailureReportsCleanErrorWithoutStackTrace(@TempDir Path tempDir) throws IOException {
    Path file = tempDir.resolve("demo.tl");
    Path fileBlockingOutDir = tempDir.resolve("not-a-dir");
    Files.writeString(file, VALID_SOURCE, StandardCharsets.UTF_8);
    Files.writeString(fileBlockingOutDir, "occupied", StandardCharsets.UTF_8);

    RunResult result = invoke("build", file.toString(), "-o", fileBlockingOutDir.toString());

    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stdout());
    assertTrue(result.stderr().contains("error:"));
    assertFalse(result.stderr().contains("\tat "));
  }

  @Test
  void outlineShowsSignaturesTypesAndContractsWithoutBodies(@TempDir Path dir) throws IOException {
    writeOutlineProject(dir);
    for (var result :
        List.of(
            invoke("outline", dir.toString()), invoke("outline", "--compact", dir.toString()))) {
      assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
      String text = result.stdout();
      for (String part :
          List.of(
              "module shop.inventory",
              "module shop.rates",
              "record Item",
              "enum Tag",
              "Clearance",
              "pub fn total",
              "requires item.price >= 0",
              "ensures result >= 0",
              "fn helper",
              "pub io fn report",
              "test \"total handles items\"")) {
        assertTrue(text.contains(part), text);
      }
      assertNoOutlineBodies(text);
    }
    var compact = invoke("outline", "--compact", "--json", dir.toString());
    var inventory = contextModules(compact).get(0).getAsJsonObject();
    assertNoOutlineBodies(compact.stdout());
    assertEquals("shop.inventory", inventory.get("name").getAsString());
    assertTrue(inventory.get("file").getAsString().endsWith("inventory.tl"));
    assertEquals(2, inventory.getAsJsonArray("imports").size());
    var total = inventory.getAsJsonArray("declarations").get(3).getAsJsonObject();
    assertEquals("total", total.get("name").getAsString());
    assertEquals("fn", total.get("kind").getAsString());
    assertEquals(10, total.get("line").getAsInt());
    String signature = total.get("source").getAsString();
    assertEquals(1, signature.lines().count());
    assertTrue(signature.contains("ensures result >= 0"), signature);
    assertEquals(2, inventory.getAsJsonArray("tests").size());
  }

  @Test
  void sliceExpandsOnlySelectedDependencies(@TempDir Path dir) throws IOException {
    writeOutlineProject(dir);
    String selector = "shop.inventory::total";
    RunResult result = invoke("slice", selector, dir.toString());
    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    String text = result.stdout();
    for (String part :
        List.of(
            "pub fn total",
            "111111",
            "record Item",
            "enum Tag",
            "fn helper",
            "fn vat",
            "total handles items",
            "555555")) {
      assertTrue(text.contains(part), text);
    }
    for (String part :
        List.of("222222", "444444", "unrelated", "report", "std.io", "DEFAULT_TAX")) {
      assertFalse(text.contains(part), text);
    }
    var expanded = invoke("slice", selector, "--depth", "1", "--json", dir.toString());
    var modules = contextModules(expanded);
    assertEquals(2, modules.size());
    var tests = modules.get(0).getAsJsonObject().getAsJsonArray("tests");
    assertEquals(1, tests.size());
    assertEquals("total handles items", tests.get(0).getAsJsonObject().get("name").getAsString());
    assertTrue(expanded.stdout().contains("222222"));
    assertTrue(expanded.stdout().contains("444444"));
    assertFalse(expanded.stdout().contains("unrelated"));
  }

  @Test
  void sliceUnknownWellFormedSelectorReportsE101Json(@TempDir Path dir) throws IOException {
    writeOutlineProject(dir);
    var result = invoke("slice", "shop.inventory::tota", "--json", dir.toString());
    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stderr());
    var root = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertFalse(root.get("ok").getAsBoolean());
    var error = root.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
    assertEquals("E101_UNKNOWN_SYMBOL", error.get("code").getAsString());
    assertEquals("total", error.getAsJsonArray("candidates").get(0).getAsString());
  }

  private static JsonObject replaceReport(RunResult result, boolean ok) {
    assertEquals(ok ? Main.EXIT_OK : Main.EXIT_ERROR, result.exitCode(), result.stderr());
    assertEquals("", result.stderr());
    var root = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertEquals(Set.of("ok", "durationMs", "diagnostics"), root.keySet());
    assertEquals(ok, root.get("ok").getAsBoolean());
    assertTrue(root.get("durationMs").getAsLong() >= 0);
    return root;
  }

  private static RunResult replace(String stdin, String selector, Path path) {
    return invokeWithStdin(stdin, "replace", selector, "--stdin", path.toString());
  }

  @Test
  void replaceEditsFileAndDirectoryPreservingSurroundingText(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("demo.tl");
    String before = "module demo\n// keep before\n\n";
    String after = "\n\n// keep after\nfn helper() -> Int { 2 }\n";
    Files.writeString(file, before + "pub fn answer() -> Int { 1 }" + after);
    String replacement = "pub fn answer() -> Int { 42 }";
    var fileRoot = replaceReport(replace(replacement, "demo::answer", file), true);

    assertEquals(0, fileRoot.getAsJsonArray("diagnostics").size());
    assertEquals(before + replacement + after, Files.readString(file));

    Path project = dir.resolve("project");
    writeOutlineProject(project);
    String vat = "pub fn vat(n: Int) -> Int { n + 7 }";
    var dirRoot = replaceReport(replace(vat, "shop.rates::vat", project), true);

    assertEquals(0, dirRoot.getAsJsonArray("diagnostics").size());
    assertEquals(
        RATES_SOURCE.replace("n + 444444", "n + 7"),
        Files.readString(project.resolve("shop/rates.tl")));
    assertEquals(INVENTORY_SOURCE, Files.readString(project.resolve("shop/inventory.tl")));
  }

  @Test
  void replaceRejectsInvalidInputWithoutWritingFile(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("demo.tl");
    String original = "module demo\npub fn answer() -> Int { 1 }\n";
    Files.writeString(file, original);
    for (String input :
        List.of(
            "pub fn answer() -> Int {",
            "pub fn other() -> Int { 2 }",
            "pub fn answer() -> Int { 2 }\nfn extra() -> Int { 3 }")) {
      var root = replaceReport(replace(input, "demo::answer", file), false);
      var error = root.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
      assertEquals("E004_SYNTAX_ERROR", error.get("code").getAsString());
      assertEquals("<stdin>", error.get("file").getAsString());
      assertEquals(original, Files.readString(file));
    }
  }

  @Test
  void replaceUnknownSelectorReportsE101WithoutWriting(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("demo.tl");
    String original = "module demo\npub fn answer() -> Int { 1 }\n";
    Files.writeString(file, original);
    var root =
        replaceReport(replace("pub fn missing() -> Int { 2 }", "demo::missing", file), false);

    var error = root.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
    assertEquals("E101_UNKNOWN_SYMBOL", error.get("code").getAsString());
    assertEquals(original, Files.readString(file));
  }

  @Test
  void fmtRewritesFileAndSecondRunIsSilent(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("demo.tl");
    Files.writeString(file, UNFORMATTED_SOURCE, StandardCharsets.UTF_8);

    RunResult first = invoke("fmt", file.toString());

    assertEquals(Main.EXIT_OK, first.exitCode(), first.stderr());
    assertEquals("", first.stderr());
    assertEquals(List.of(file.toString()), first.stdout().lines().toList());
    assertEquals(FORMATTED_SOURCE, Files.readString(file));

    RunResult second = invoke("fmt", file.toString());

    assertEquals(Main.EXIT_OK, second.exitCode(), second.stderr());
    assertEquals("", second.stdout());
    assertEquals("", second.stderr());
    assertEquals(FORMATTED_SOURCE, Files.readString(file));
  }

  @Test
  void fmtCheckReportsDirtyPathWithoutWritingAndIsSilentWhenClean(@TempDir Path dir)
      throws IOException {
    Path file = dir.resolve("demo.tl");
    Files.writeString(file, UNFORMATTED_SOURCE, StandardCharsets.UTF_8);

    RunResult dirty = invoke("fmt", "--check", file.toString());

    assertEquals(Main.EXIT_ERROR, dirty.exitCode());
    assertEquals(List.of(file.toString()), dirty.stdout().lines().toList());
    assertEquals("", dirty.stderr());
    assertEquals(UNFORMATTED_SOURCE, Files.readString(file));

    Files.writeString(file, FORMATTED_SOURCE, StandardCharsets.UTF_8);
    RunResult clean = invoke("fmt", "--check", file.toString());

    assertEquals(Main.EXIT_OK, clean.exitCode());
    assertEquals("", clean.stdout());
    assertEquals("", clean.stderr());
    assertEquals(FORMATTED_SOURCE, Files.readString(file));
  }

  @Test
  void fmtDirectoryIsRecursiveSortedAndSkipsNonTlFiles(@TempDir Path dir) throws IOException {
    writeModule(dir, "alpha.tl", UNFORMATTED_SOURCE);
    writeModule(dir, "nested/beta.tl", UNFORMATTED_SOURCE);
    writeModule(dir, "zeta.tl", UNFORMATTED_SOURCE);
    writeModule(dir, "notes.txt", UNFORMATTED_SOURCE);
    List<String> dirty =
        List.of(
            dir.resolve("alpha.tl").toString(),
            dir.resolve("nested/beta.tl").toString(),
            dir.resolve("zeta.tl").toString());

    RunResult check = invoke("fmt", "--check", dir.toString());

    assertEquals(Main.EXIT_ERROR, check.exitCode());
    assertEquals(dirty, check.stdout().lines().toList());
    assertEquals("", check.stderr());
    assertEquals(UNFORMATTED_SOURCE, Files.readString(dir.resolve("alpha.tl")));
    assertEquals(UNFORMATTED_SOURCE, Files.readString(dir.resolve("nested/beta.tl")));
    assertEquals(UNFORMATTED_SOURCE, Files.readString(dir.resolve("zeta.tl")));

    RunResult result = invoke("fmt", dir.toString());

    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr());
    assertEquals("", result.stderr());
    assertEquals(dirty, result.stdout().lines().toList());
    assertEquals(FORMATTED_SOURCE, Files.readString(dir.resolve("alpha.tl")));
    assertEquals(FORMATTED_SOURCE, Files.readString(dir.resolve("nested/beta.tl")));
    assertEquals(FORMATTED_SOURCE, Files.readString(dir.resolve("zeta.tl")));
    assertEquals(UNFORMATTED_SOURCE, Files.readString(dir.resolve("notes.txt")));
  }

  @Test
  void fmtSyntaxErrorPrintsDiagnosticsAndDoesNotWriteAnyFile(@TempDir Path dir) throws IOException {
    Path bad = dir.resolve("z.tl");
    Files.writeString(bad, INVALID_LEXER_SOURCE, StandardCharsets.UTF_8);
    for (List<String> args :
        List.of(List.of("fmt", bad.toString()), List.of("fmt", "--check", bad.toString()))) {
      RunResult single = invoke(args.toArray(String[]::new));

      assertEquals(Main.EXIT_ERROR, single.exitCode());
      assertEquals("", single.stdout());
      assertTrue(single.stderr().contains("E003_SEMICOLON_FORBIDDEN"), single.stderr());
      assertTrue(single.stderr().contains(bad.toString()), single.stderr());
      assertFalse(single.stderr().contains("\tat "));
      assertEquals(INVALID_LEXER_SOURCE, Files.readString(bad));
    }

    Path good = dir.resolve("a.tl");
    Files.writeString(good, UNFORMATTED_SOURCE, StandardCharsets.UTF_8);
    RunResult result = invoke("fmt", dir.toString());

    assertEquals(Main.EXIT_ERROR, result.exitCode());
    assertEquals("", result.stdout());
    assertTrue(result.stderr().contains("E003_SEMICOLON_FORBIDDEN"), result.stderr());
    assertTrue(result.stderr().contains(bad.toString()), result.stderr());
    assertFalse(result.stderr().contains("\tat "));
    assertEquals(UNFORMATTED_SOURCE, Files.readString(good));
    assertEquals(INVALID_LEXER_SOURCE, Files.readString(bad));
  }

  private static void writeOutlineProject(Path root) throws IOException {
    writeModule(root, "shop/rates.tl", RATES_SOURCE);
    writeModule(root, "shop/inventory.tl", INVENTORY_SOURCE);
  }

  private static void assertNoOutlineBodies(String output) {
    for (String body :
        List.of(
            "111111",
            "222222",
            "333333",
            "444444",
            "555555",
            "666666",
            "987654",
            "REPORT_BODY_ONLY")) {
      assertFalse(output.contains(body), output);
    }
  }

  private static JsonArray contextModules(RunResult result) {
    assertEquals(Main.EXIT_OK, result.exitCode(), result.stderr() + result.stdout());
    assertEquals("", result.stderr());
    var root = JsonParser.parseString(result.stdout()).getAsJsonObject();
    assertTrue(root.get("ok").getAsBoolean());
    return root.getAsJsonArray("modules");
  }
}
