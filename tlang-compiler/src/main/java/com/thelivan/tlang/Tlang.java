package com.thelivan.tlang;

import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.parser.Parser;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import tlang.runtime.Unit;

/** Entry points for checking and compiling source files and module directories. */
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

  public static List<Diagnostic> check(Path path) throws IOException {
    if (Files.isDirectory(path)) {
      return Project.check(path);
    }
    return check(path.toString(), Files.readString(path, StandardCharsets.UTF_8));
  }

  enum Mode {
    BUILD,
    RUN,
    TEST
  }

  public static List<Diagnostic> build(Path path, Path output) throws IOException {
    return build(path, output, Mode.BUILD).diagnostics();
  }

  public static List<Diagnostic> buildTests(Path path, Path output) throws IOException {
    return build(path, output, Mode.TEST).diagnostics();
  }

  public static BuildResult buildPath(Path path, Path output) throws IOException {
    return build(path, output, Mode.RUN);
  }

  private static BuildResult build(Path path, Path output, Mode mode) throws IOException {
    if (Files.isDirectory(path)) {
      return Project.build(path, output, mode);
    }
    return compileModule(
        path.toString(), Files.readString(path, StandardCharsets.UTF_8), output, mode);
  }

  public record BuildResult(List<Diagnostic> diagnostics, Optional<String> mainClass) {
    public BuildResult {
      diagnostics = List.copyOf(diagnostics);
    }
  }

  public static BuildResult buildModule(String file, String source, Path output)
      throws IOException {
    return compileModule(file, source, output, Mode.BUILD);
  }

  private static BuildResult compileModule(String file, String source, Path output, Mode mode)
      throws IOException {
    var checked = analyze(file, source, true);
    if (!checked.diagnostics().isEmpty()) {
      return new BuildResult(checked.diagnostics(), Optional.empty());
    }
    var generated =
        new JavaEmitter(checked.checked(), checked.symbols()).emit(checked.module(), mode);
    return compileModules(List.of(generated), output, false);
  }

  static BuildResult compileModules(
      List<JavaEmitter.Output> modules, Path output, boolean requireUniqueMain) throws IOException {
    var mains =
        modules.stream()
            .filter(JavaEmitter.Output::runnable)
            .map(JavaEmitter.Output::className)
            .toList();
    if (requireUniqueMain && mains.size() > 1) {
      throw new IOException("Multiple main functions found: " + String.join(", ", mains));
    }
    var javaFiles = new ArrayList<Path>();
    for (var module : modules) {
      String relative = module.className().replace('.', '/');
      Path java = output.resolve("sources").resolve(relative + ".java");
      Files.createDirectories(java.getParent());
      Files.writeString(java, module.source());
      Files.writeString(java.resolveSibling(java.getFileName() + ".map.tsv"), module.lineMap());
      javaFiles.add(java);
    }
    compile(javaFiles, output);
    return new BuildResult(
        List.of(), mains.size() == 1 ? Optional.of(mains.getFirst()) : Optional.empty());
  }

  private record Analysis(
      SourceModule module, Symbols symbols, Checked checked, List<Diagnostic> diagnostics) {}

  private static Analysis analyze(String file, String source, boolean build) {
    var bag = new DiagnosticBag();
    SourceModule module = Parser.parseModule(file, source, bag);
    var problems = new Problems(file, source, bag);
    var symbols = new Symbols(module, problems);
    Checked checked =
        bag.hasErrors() ? Checked.empty() : new Checker(symbols, problems, build).check(module);
    return new Analysis(module, symbols, checked, bag.diagnostics());
  }

  private static void compile(List<Path> javaFiles, Path output) throws IOException {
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
      compileWithJdk(javaFiles, options);
      return;
    }
    var compiler = ToolProvider.getSystemJavaCompiler();
    if (compiler == null) {
      throw new IOException("Building tlang requires a JDK with javac");
    }
    var errors = new DiagnosticCollector<JavaFileObject>();
    try (var files = compiler.getStandardFileManager(errors, Locale.ROOT, StandardCharsets.UTF_8)) {
      var task =
          compiler.getTask(
              null, files, errors, options, null, files.getJavaFileObjectsFromPaths(javaFiles));
      if (!task.call()) {
        throw new IOException(
            "javac rejected generated source "
                + javaFiles.getFirst()
                + "\n"
                + errors.getDiagnostics());
      }
    }
  }

  // Native Image has no system Java compiler. Only the Java backend needs a local JDK.
  private static void compileWithJdk(List<Path> javaFiles, List<String> options)
      throws IOException {
    var builder = new ProcessBuilder(jdkTool("javac"));
    builder.command().addAll(options);
    for (Path java : javaFiles) {
      builder.command().add(java.toAbsolutePath().toString());
    }
    Process process;
    try {
      process = builder.inheritIO().start();
    } catch (IOException e) {
      throw new IOException("Building tlang requires JDK 21+ with javac in JAVA_HOME or PATH", e);
    }
    try {
      if (process.waitFor() != 0) {
        throw new IOException("javac rejected generated source " + javaFiles.getFirst());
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
