package com.thelivan.tlang.cli;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tlang.runtime.TPanicException;
import tlang.runtime.TRuntime;
import tlang.runtime.TestModule;

/** Runs in a separate JVM, including when launched from the native CLI. */
final class SuiteRunner {
  private record Test(Method method, TestModule.Case info) {}

  private record Location(String file, int line) {}

  private final Map<String, String> files = new HashMap<>();
  private final Path sources;

  private SuiteRunner(Path sources) {
    this.sources = sources;
  }

  public static void main(String[] args) throws IOException, ClassNotFoundException {
    Path output = Path.of(args[0]);
    var worker = new SuiteRunner(output.resolve("sources"));
    var tests = worker.discover(args[1]);
    var failures = new JsonArray();
    // Collect in source order even when pure tests finish out of order.
    tests.parallelStream()
        .filter(t -> !t.info().io())
        .map(worker::run)
        .flatMap(Optional::stream)
        .forEachOrdered(failures::add);
    for (Test test : tests) {
      if (test.info().io()) {
        worker.run(test).ifPresent(failures::add);
      }
    }
    var report = new JsonObject();
    report.addProperty("passed", tests.size() - failures.size());
    report.add("failures", failures);
    Files.writeString(output.resolve("report.json"), report.toString());
  }

  private List<Test> discover(String filter) throws IOException, ClassNotFoundException {
    var tests = new ArrayList<Test>();
    try (var paths = Files.walk(sources)) {
      for (Path path : paths.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
        String relative = sources.relativize(path).toString();
        String name =
            relative
                .substring(0, relative.length() - ".java".length())
                .replace(File.separatorChar, '.');
        // Discovering a filtered-out test must not trigger its module's initializers.
        Class<?> type = Class.forName(name, false, Thread.currentThread().getContextClassLoader());
        files.put(name, type.getAnnotation(TestModule.class).file());
        for (Method method : type.getDeclaredMethods()) {
          var info = method.getAnnotation(TestModule.Case.class);
          if (info != null && info.name().contains(filter)) {
            tests.add(new Test(method, info));
          }
        }
      }
    }
    tests.sort(
        Comparator.comparing((Test t) -> t.method().getDeclaringClass().getName())
            .thenComparingInt(t -> t.info().line()));
    return tests;
  }

  private Optional<JsonObject> run(Test test) {
    try {
      test.method().invoke(null);
      return Optional.empty();
    } catch (IllegalAccessException e) {
      throw new IllegalStateException(e);
    } catch (InvocationTargetException | ExceptionInInitializerError | NoClassDefFoundError e) {
      Throwable cause = e;
      while ((cause instanceof InvocationTargetException
              || cause instanceof ExceptionInInitializerError)
          && cause.getCause() != null) {
        cause = cause.getCause();
      }
      return Optional.of(failure(test, cause));
    }
  }

  private JsonObject failure(Test test, Throwable cause) {
    var result = new JsonObject();
    result.addProperty("test", test.info().name());
    if (cause instanceof TPanicException panic && !panic.file().isEmpty()) {
      result.addProperty("kind", panic.kind());
      result.addProperty("file", panic.file());
      result.addProperty("line", panic.line());
      result.addProperty("expression", panic.expression());
      if (panic.kind().equals("ASSERTION_FAILED")) {
        result.addProperty("left", panic.left());
        result.addProperty("right", panic.right());
      }
      if (!panic.getMessage().equals("Assertion failed: " + panic.expression())) {
        result.addProperty("message", panic.getMessage());
      }
      if (panic.diff() != null) {
        var diff = new JsonObject();
        diff.addProperty("path", panic.diff().path());
        diff.add("actual", value(panic.diff().actual()));
        diff.add("expected", value(panic.diff().expected()));
        result.add("diff", diff);
      }
    } else {
      Location location = locate(test, cause);
      result.addProperty("kind", "PANIC");
      result.addProperty("file", location.file());
      result.addProperty("line", location.line());
      result.addProperty(
          "message", cause.getMessage() == null ? cause.toString() : cause.getMessage());
    }
    return result;
  }

  private static JsonElement value(Object value) {
    return switch (value) {
      case null -> JsonNull.INSTANCE;
      case Boolean b -> new JsonPrimitive(b);
      case Double d when !Double.isFinite(d) -> new JsonPrimitive(d.toString());
      case Number n -> new JsonPrimitive(n);
      default -> new JsonPrimitive(TRuntime.show(value));
    };
  }

  private Location locate(Test test, Throwable cause) {
    for (var frame : cause.getStackTrace()) {
      String name = frame.getClassName();
      if (files.containsKey(name)) {
        Path map = sources.resolve(name.replace('.', '/') + ".java.map.tsv");
        String prefix = frame.getLineNumber() + "\t";
        try (var rows = Files.lines(map)) {
          var row = rows.filter(line -> line.startsWith(prefix)).findFirst();
          if (row.isPresent()) {
            return new Location(files.get(name), Integer.parseInt(row.get().split("\t")[2]));
          }
        } catch (IOException e) {
          break; // Fall back to the test declaration if no source map is available.
        }
      }
    }
    return new Location(files.get(test.method().getDeclaringClass().getName()), test.info().line());
  }
}
