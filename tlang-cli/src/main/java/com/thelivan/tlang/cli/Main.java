package com.thelivan.tlang.cli;

import com.thelivan.tlang.Tlang;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.Severity;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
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

@Command(name = "tlang", description = "Check, build and run a single tlang module.")
public final class Main {
  static final int EXIT_OK = 0;
  static final int EXIT_ERROR = 1;
  static final int EXIT_USAGE = 2;

  private final PrintStream out;
  private final PrintStream err;

  @CommandLine.Spec CommandLine.Model.CommandSpec spec;

  @Option(
      names = {"-h", "--help"},
      usageHelp = true,
      scope = ScopeType.INHERIT,
      description = "Show this help.")
  boolean help;

  private Main(PrintStream out, PrintStream err) {
    this.out = out;
    this.err = err;
  }

  public static void main(String[] args) {
    int status = run(args, System.out, System.err);
    if (status != EXIT_OK) {
      System.exit(status);
    }
  }

  static int run(String[] args, PrintStream out, PrintStream err) {
    return new CommandLine(new Main(out, err))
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

  @Command(description = "Check a module without generating Java.")
  int check(
      @Parameters(paramLabel = "<file.tl>") Path file,
      @Option(names = "--json", description = "Print structured diagnostics.") boolean json)
      throws IOException {
    long start = System.nanoTime();
    var diagnostics = Tlang.check(file.toString(), read(file));
    if (json) {
      boolean ok = diagnostics.stream().noneMatch(d -> d.severity() == Severity.ERROR);
      out.println(
          JsonRenderer.renderCheck(ok, (System.nanoTime() - start) / 1_000_000L, diagnostics));
      return ok ? EXIT_OK : EXIT_ERROR;
    }
    return report(diagnostics);
  }

  @Command(description = "Compile a module to Java 21 classes.")
  int build(
      @Parameters(paramLabel = "<file.tl>") Path file,
      @Option(
              names = "-o",
              paramLabel = "<dir>",
              defaultValue = "build/tlang",
              description = "Output directory (default: ${DEFAULT-VALUE}).")
          Path output)
      throws IOException {
    return report(Tlang.build(file.toString(), read(file), output));
  }

  @Command(
      name = "run",
      description = "Compile and run main().",
      customSynopsis = "tlang run [-h] <file.tl> [-- args...]")
  int runProgram(
      @Parameters(index = "0", paramLabel = "<file.tl>") Path file,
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
        throw new CommandLine.ParameterException(
            sub.commandSpec().commandLine(), "Place program arguments after --");
      }
    }
    String source = read(file);
    Path output = Files.createTempDirectory("tlang-run-");
    try {
      var build = Tlang.buildModule(file.toString(), source, output);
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

  private static String read(Path file) throws IOException {
    if (Files.isDirectory(file)) {
      throw new IOException("path is a directory: " + file);
    }
    return Files.readString(file);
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
