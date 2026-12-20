package com.thelivan.tlang.cli;

import com.google.gson.JsonObject;
import com.thelivan.tlang.SourceContext;
import com.thelivan.tlang.SourceFormatter;
import com.thelivan.tlang.SymbolReplacer;
import com.thelivan.tlang.SymbolSelector;
import com.thelivan.tlang.Tlang;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.Severity;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ScopeType;

@Command(name = "tlang", description = "Inspect, format, check, build, run and test tlang modules.")
public final class Main {
  static final int EXIT_OK = 0;
  static final int EXIT_ERROR = 1;
  static final int EXIT_USAGE = 2;

  private final InputStream in;
  private final PrintStream out;
  private final PrintStream err;

  @CommandLine.Spec CommandLine.Model.CommandSpec spec;

  @Option(
      names = {"-h", "--help"},
      usageHelp = true,
      scope = ScopeType.INHERIT,
      description = "Show this help.")
  boolean help;

  private Main(InputStream in, PrintStream out, PrintStream err) {
    this.in = in;
    this.out = out;
    this.err = err;
  }

  public static void main(String[] args) {
    int status = run(args, System.in, System.out, System.err);
    if (status != EXIT_OK) {
      System.exit(status);
    }
  }

  static int run(String[] args, InputStream in, PrintStream out, PrintStream err) {
    return new CommandLine(new Main(in, out, err))
        .setExpandAtFiles(false)
        .setOut(new PrintWriter(out, true))
        .setErr(new PrintWriter(err, true))
        .setParameterExceptionHandler(
            (e, argv) -> {
              err.println("error: " + e.getMessage());
              e.getCommandLine().usage(err);
              return EXIT_USAGE;
            })
        .setExecutionExceptionHandler(
            (e, cmd, parse) -> {
              if (e instanceof NoSuchFileException missing) {
                err.println("error: file not found: " + missing.getFile());
              } else {
                err.println("error: " + e.getMessage());
              }
              return EXIT_ERROR;
            })
        .execute(args);
  }

  @Command(description = "Check a module or directory without generating Java.")
  int check(
      @Parameters(paramLabel = "<path>") Path file,
      @Option(names = "--json", description = "Print structured diagnostics.") boolean json)
      throws IOException {
    long start = System.nanoTime();
    var diagnostics = Tlang.check(file);
    return json ? jsonReport(diagnostics, start) : report(diagnostics);
  }

  private int jsonReport(List<Diagnostic> diagnostics, long start) {
    boolean ok = diagnostics.stream().noneMatch(d -> d.severity() == Severity.ERROR);
    out.println(
        JsonRenderer.renderCheck(ok, (System.nanoTime() - start) / 1_000_000L, diagnostics));
    return ok ? EXIT_OK : EXIT_ERROR;
  }

  @Command(description = "Format a module or directory and list changed files.")
  int fmt(
      @Parameters(paramLabel = "<path>") Path file,
      @Option(names = "--check", description = "List unformatted files and exit 1 without writing.")
          boolean check)
      throws IOException {
    var result = SourceFormatter.format(file, check);
    result.changed().forEach(out::println);
    int status = report(result.diagnostics());
    return check && !result.changed().isEmpty() ? EXIT_ERROR : status;
  }

  @Command(description = "Show types, constants and function signatures without bodies.")
  int outline(
      @Parameters(paramLabel = "<path>") Path file,
      @Option(names = "--compact", description = "Use one line per declaration.") boolean compact,
      @Option(names = "--json", description = "Print structured source context.") boolean json)
      throws IOException {
    long start = System.nanoTime();
    return context(SourceContext.outline(file, compact), json, compact, start);
  }

  @Command(description = "Show a declaration with its dependencies and directly related tests.")
  int slice(
      @Parameters(index = "0", paramLabel = "<module::symbol>") String selector,
      @Parameters(index = "1", paramLabel = "<path>") Path file,
      @Option(
              names = "--depth",
              paramLabel = "N",
              defaultValue = "0",
              description = "Expand N levels of dependency bodies (default: 0).")
          int depth,
      @Option(names = "--json", description = "Print structured source context.") boolean json)
      throws IOException {
    if (depth < 0 || !SymbolSelector.isValid(selector)) {
      throw usageError("Expected module::symbol and a non-negative --depth");
    }
    long start = System.nanoTime();
    return context(SourceContext.slice(file, selector, depth), json, false, start);
  }

  @Command(description = "Atomically replace one top-level declaration and print JSON diagnostics.")
  int replace(
      @Parameters(index = "0", paramLabel = "<module::symbol>") String selector,
      @Parameters(index = "1", paramLabel = "<path>") Path file,
      @Option(
              names = "--stdin",
              required = true,
              description = "Read a complete UTF-8 declaration from stdin.")
          boolean stdin)
      throws IOException {
    if (!stdin || !SymbolSelector.isValid(selector)) {
      throw usageError("Expected module::symbol and --stdin");
    }
    long start = System.nanoTime();
    String input =
        StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(in.readAllBytes())).toString();
    return jsonReport(SymbolReplacer.replace(file, selector, input), start);
  }

  private CommandLine.ParameterException usageError(String message) {
    return new CommandLine.ParameterException(
        spec.commandLine().getParseResult().subcommand().commandSpec().commandLine(), message);
  }

  private int context(SourceContext context, boolean json, boolean compact, long start) {
    boolean failed = context.diagnostics().stream().anyMatch(d -> d.severity() == Severity.ERROR);
    if (json) {
      out.println(
          failed
              ? JsonRenderer.renderCheck(
                  false, (System.nanoTime() - start) / 1_000_000L, context.diagnostics())
              : JsonRenderer.renderContext(context, compact));
    } else if (report(context.diagnostics()) == EXIT_OK) {
      for (var module : context.modules()) {
        out.println("module " + module.name());
        module.imports().forEach(out::println);
        for (var item : module.declarations()) {
          if (!compact) {
            out.println();
          }
          out.println(item.source());
        }
        for (var test : module.tests()) {
          if (!compact) {
            out.println();
          }
          out.println(test.source());
        }
        out.println();
      }
    }
    return failed ? EXIT_ERROR : EXIT_OK;
  }

  @Command(description = "Compile a module or directory to Java 21 classes.")
  int build(
      @Parameters(paramLabel = "<path>") Path file,
      @Option(
              names = "-o",
              paramLabel = "<dir>",
              defaultValue = "build/tlang",
              description = "Output directory (default: ${DEFAULT-VALUE}).")
          Path output)
      throws IOException {
    return report(Tlang.build(file, output));
  }

  @Command(
      name = "run",
      description = "Compile and run main().",
      customSynopsis = "tlang run [-h] <path> [-- args...]")
  int runProgram(
      @Parameters(index = "0", paramLabel = "<path>") Path file,
      @Parameters(
              index = "1..*",
              arity = "0..*",
              paramLabel = "arg",
              description = "Program arguments after --.")
          List<String> args)
      throws IOException {
    if (args != null && !args.isEmpty()) {
      var sub = spec.commandLine().getParseResult().subcommand();
      var subArgs = sub.originalArgs();
      int separator = subArgs.indexOf("--");
      if (separator <= 0 || !subArgs.subList(separator + 1, subArgs.size()).equals(args)) {
        throw usageError("Place program arguments after --");
      }
    }
    Path output = Files.createTempDirectory("tlang-run-");
    try {
      var build = Tlang.buildPath(file, output);
      if (report(build.diagnostics()) != EXIT_OK) {
        return EXIT_ERROR;
      }
      String main =
          build
              .mainClass()
              .orElseThrow(
                  () -> new IOException(file + " needs a parameterless fn main() returning Unit"));
      return Runner.launch(output, main, args == null ? List.of() : args, out);
    } finally {
      Runner.clean(output);
    }
  }

  @Command(description = "Compile and run tests in a module or directory.")
  int test(
      @Parameters(paramLabel = "<path>") Path file,
      @Option(names = "--json", description = "Print a structured test report.") boolean json,
      @Option(
              names = "--filter",
              paramLabel = "<substring>",
              defaultValue = "",
              description = "Select tests by a substring of module::name.")
          String filter)
      throws IOException {
    long start = System.nanoTime();
    Path output = Files.createTempDirectory("tlang-test-");
    try {
      var diagnostics = Tlang.buildTests(file, output);
      if (!diagnostics.isEmpty()) {
        if (!json) {
          return report(diagnostics);
        }
        return jsonReport(diagnostics, start);
      }
      var result = Runner.tests(output, filter, json ? err : out);
      int failed = result.getAsJsonArray("failures").size();
      long elapsed = (System.nanoTime() - start) / 1_000_000L;
      if (json) {
        result.addProperty("ok", failed == 0);
        result.addProperty("durationMs", elapsed);
        result.addProperty("failed", failed);
        out.println(result);
      } else {
        for (var failure : result.getAsJsonArray("failures")) {
          printFailure(failure.getAsJsonObject());
        }
        out.printf(
            "%d passed, %d failed (%d ms)%n", result.get("passed").getAsInt(), failed, elapsed);
      }
      return failed == 0 ? EXIT_OK : EXIT_ERROR;
    } finally {
      Runner.clean(output);
    }
  }

  private void printFailure(JsonObject failure) {
    out.printf(
        "FAIL %s (%s:%d)%n",
        failure.get("test").getAsString(),
        failure.get("file").getAsString(),
        failure.get("line").getAsInt());
    if (failure.has("message")) {
      out.println("  " + failure.get("message").getAsString());
    }
    if (failure.get("kind").getAsString().equals("ASSERTION_FAILED")) {
      out.println("  assert " + failure.get("expression").getAsString());
      if (failure.has("diff")) {
        var diff = failure.getAsJsonObject("diff");
        String path = diff.get("path").getAsString();
        out.printf(
            "  %s%sactual %s, expected %s%n",
            path, path.isEmpty() ? "" : ": ", diff.get("actual"), diff.get("expected"));
      } else {
        out.printf(
            "  left %s, right %s%n",
            failure.get("left").getAsString(), failure.get("right").getAsString());
      }
    }
  }

  private int report(List<Diagnostic> diagnostics) {
    int status = EXIT_OK;
    for (Diagnostic d : diagnostics) {
      if (d.severity() == Severity.ERROR) {
        status = EXIT_ERROR;
      }
      err.printf(
          "%s:%d:%d: %s[%s]: %s%n",
          d.file(),
          d.span().startLine(),
          d.span().startCol(),
          d.severity().name().toLowerCase(Locale.ROOT),
          d.code(),
          d.message());
      d.suggestedFixes().forEach(fix -> err.println("  help: " + fix.description()));
    }
    return status;
  }
}
