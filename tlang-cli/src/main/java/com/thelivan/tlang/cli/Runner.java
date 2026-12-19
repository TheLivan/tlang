package com.thelivan.tlang.cli;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.thelivan.tlang.Tlang;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

final class Runner {
  private Runner() {}

  static int launch(Path output, String mainClass, List<String> args, PrintStream out)
      throws IOException {
    return launch(output + File.pathSeparator + Tlang.runtimePath(), mainClass, args, out);
  }

  static JsonObject tests(Path output, String filter, PrintStream out) throws IOException {
    String classpath =
        String.join(
            File.pathSeparator,
            output.toString(),
            Tlang.runtimePath().toString(),
            dependency(output, SuiteRunner.class, "tlang-cli.jar").toString(),
            dependency(output, Gson.class, "gson.jar").toString());
    int status =
        launch(classpath, SuiteRunner.class.getName(), List.of(output.toString(), filter), out);
    if (status != 0) {
      throw new IOException("Test worker exited with status " + status);
    }
    return JsonParser.parseString(Files.readString(output.resolve("report.json")))
        .getAsJsonObject();
  }

  private static Path dependency(Path output, Class<?> type, String name) throws IOException {
    if (System.getProperty("org.graalvm.nativeimage.imagecode") != null) {
      try (var in = Runner.class.getResourceAsStream("/" + name)) {
        if (in == null) {
          throw new IOException("Native image is missing " + name);
        }
        Path jar = output.resolve(name);
        Files.copy(in, jar);
        return jar;
      }
    }
    try {
      return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    } catch (URISyntaxException e) {
      throw new IOException("Cannot locate " + name, e);
    }
  }

  private static int launch(String classpath, String mainClass, List<String> args, PrintStream out)
      throws IOException {
    var builder = new ProcessBuilder(Tlang.jdkTool("java"), "-cp", classpath, mainClass);
    builder.command().addAll(args);
    builder.redirectInput(ProcessBuilder.Redirect.INHERIT);
    builder.redirectError(ProcessBuilder.Redirect.INHERIT);
    var process = builder.start();
    try (var stdout = process.getInputStream()) {
      stdout.transferTo(out);
      return process.waitFor();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Program interrupted", e);
    } finally {
      process.destroy();
    }
  }

  static void clean(Path directory) throws IOException {
    try (var paths = Files.walk(directory)) {
      for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(path);
      }
    }
  }
}
