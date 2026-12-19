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
  private static final boolean NATIVE =
      System.getProperty("org.graalvm.nativeimage.imagecode") != null;
  private static Path extractedRuntime;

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
    var problems = new Problems(file, source, bag);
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
    if (NATIVE) {
      compileWithJdk(java, options);
      return;
    }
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

  // Native Image has no system Java compiler. Only the Java backend needs a local JDK.
  private static void compileWithJdk(Path java, List<String> options) throws IOException {
    var builder = new ProcessBuilder(jdkTool("javac"));
    builder.command().addAll(options);
    builder.command().add(java.toAbsolutePath().toString());
    Process process;
    try {
      process = builder.inheritIO().start();
    } catch (IOException e) {
      throw new IOException("Building tlang requires JDK 21+ with javac in JAVA_HOME or PATH", e);
    }
    try {
      if (process.waitFor() != 0) {
        throw new IOException("javac rejected generated source " + java);
      }
    } catch (InterruptedException e) {
      process.destroy();
      Thread.currentThread().interrupt();
      throw new IOException("Compilation interrupted", e);
    }
  }

  public static String jdkTool(String name) {
    String home = NATIVE ? System.getenv("JAVA_HOME") : System.getProperty("java.home");
    return home == null || home.isBlank() ? name : Path.of(home, "bin", name).toString();
  }

  public static synchronized Path runtimePath() throws IOException {
    if (NATIVE) {
      if (extractedRuntime == null) {
        extractedRuntime = extractRuntime();
      }
      return extractedRuntime;
    }
    try {
      return Path.of(Unit.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    } catch (URISyntaxException e) {
      throw new IOException("Cannot locate tlang-runtime", e);
    }
  }

  private static Path extractRuntime() throws IOException {
    try (var jar = Tlang.class.getResourceAsStream("/tlang-runtime.jar")) {
      if (jar == null) {
        throw new IOException("Native image is missing tlang-runtime.jar");
      }
      Path path = Files.createTempFile("tlang-runtime-", ".jar");
      path.toFile().deleteOnExit();
      try (var out = Files.newOutputStream(path)) {
        jar.transferTo(out);
      }
      return path;
    }
  }
}
