package com.thelivan.tlang.cli;

import com.thelivan.tlang.Tlang;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

final class Runner {
  private Runner() {}

  static int launch(Path output, String mainClass, List<String> args, PrintStream out)
      throws IOException {
    var builder =
        new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp",
            output + File.pathSeparator + Tlang.runtimePath(),
            mainClass);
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
