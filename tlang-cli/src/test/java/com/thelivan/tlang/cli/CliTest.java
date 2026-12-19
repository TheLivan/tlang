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
  private static final String INVALID_LEXER_SOURCE =
      "module demo\npub fn answer() -> Int { 42; }\n";

  private record RunResult(int exitCode, String stdout, String stderr) {}

  private static RunResult invoke(String... args) {
    String executable = System.getProperty("tlang.executable");
    if (executable != null) {
      return assertDoesNotThrow(() -> invokeNative(executable, args));
    }
    var outBytes = new ByteArrayOutputStream();
    var errBytes = new ByteArrayOutputStream();
    try (var out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
        var err = new PrintStream(errBytes, true, StandardCharsets.UTF_8)) {
      int code = Main.run(args, out, err);
      return new RunResult(
          code,
          outBytes.toString(StandardCharsets.UTF_8),
          errBytes.toString(StandardCharsets.UTF_8));
    }
  }

  private static RunResult invokeNative(String executable, String... args)
      throws IOException, InterruptedException {
    var command = new ProcessBuilder(executable);
    command.command().addAll(List.of(args));
    if (args.length > 0 && args[0].equals("run")) {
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
    var process = command.redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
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
    for (String command : List.of("build", "check", "run")) {
      var result = invoke(command, "--help");
      assertEquals(Main.EXIT_OK, result.exitCode());
      assertTrue(result.stdout().contains("Usage: tlang " + command));
      assertEquals("", result.stderr());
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
        List.of("build", "a.tl", "b.tl"));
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
}
