package com.thelivan.tlang;

import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.parser.Parser;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import tlang.runtime.Unit;

/** Entry points for checking and compiling a single source module. */
public final class Tlang {
  private Tlang() {}

  public static List<Diagnostic> check(String file, String source) {
    return analyze(file, source, false).diagnostics();
  }

  public static List<Diagnostic> build(String file, String source, Path output) throws IOException {
    return buildModule(file, source, output).diagnostics();
  }

  public record BuildResult(List<Diagnostic> diagnostics, Optional<String> mainClass) {
    public BuildResult {
      diagnostics = List.copyOf(diagnostics);
    }
  }

  public static BuildResult buildModule(String file, String source, Path output)
      throws IOException {
    var checked = analyze(file, source, true);
    if (!checked.diagnostics().isEmpty()) {
      return new BuildResult(checked.diagnostics(), Optional.empty());
    }
    var generated = new JavaEmitter(checked.symbols(), checked.types()).emit(checked.module());
    String relative = generated.className().replace('.', '/');
    Path java = output.resolve("sources").resolve(relative + ".java");
    Files.createDirectories(java.getParent());
    Files.writeString(java, generated.source());
    Files.writeString(java.resolveSibling(java.getFileName() + ".map.tsv"), generated.lineMap());
    compile(java, output);
    return new BuildResult(
        checked.diagnostics(),
        generated.runnable() ? Optional.of(generated.className()) : Optional.empty());
  }

  private record Analysis(
      SourceModule module,
      Symbols symbols,
      Map<Expression, Type> types,
      List<Diagnostic> diagnostics) {}

  private static Analysis analyze(String file, String source, boolean build) {
    var bag = new DiagnosticBag();
    SourceModule module = Parser.parseModule(file, source, bag);
    var problems = new Problems(file, bag);
    var symbols = new Symbols(module, problems);
    Map<Expression, Type> types =
        bag.hasErrors() ? Map.of() : new Checker(symbols, problems, build).check(module);
    return new Analysis(module, symbols, types, bag.diagnostics());
  }

  private static void compile(Path java, Path output) throws IOException {
    var options =
        List.of(
            "--release",
            "21",
            "-proc:none",
            "-encoding",
            "UTF-8",
            "-classpath",
            runtimePath().toString(),
            "-d",
            output.toAbsolutePath().toString());
    var compiler = ToolProvider.getSystemJavaCompiler();
    if (compiler == null) {
      throw new IOException("Building tlang requires a JDK with javac");
    }
    var errors = new DiagnosticCollector<JavaFileObject>();
    try (var files = compiler.getStandardFileManager(errors, Locale.ROOT, StandardCharsets.UTF_8)) {
      var task =
          compiler.getTask(null, files, errors, options, null, files.getJavaFileObjects(java));
      if (!task.call()) {
        throw new IOException(
            "javac rejected generated source " + java + "\n" + errors.getDiagnostics());
      }
    }
  }

  public static Path runtimePath() throws IOException {
    try {
      return Path.of(Unit.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    } catch (URISyntaxException e) {
      throw new IOException("Cannot locate tlang-runtime", e);
    }
  }
}
