package tlang.std;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Objects;
import tlang.runtime.Result;
import tlang.runtime.Unit;

/** Side-effecting functions in std.io. */
public final class StdIo {
  private StdIo() {}

  public static Unit println(String s) {
    Objects.requireNonNull(s, "s");
    System.out.println(s);
    return Unit.INSTANCE;
  }

  public static Unit print(String s) {
    Objects.requireNonNull(s, "s");
    System.out.print(s);
    return Unit.INSTANCE;
  }

  public static Result<String, String> readLine() {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    boolean newline = false;
    try {
      while (true) {
        int b = System.in.read();
        if (b == -1) {
          if (bytes.size() == 0) {
            return new Result.Err<>("EOF");
          }
          break;
        }
        if (b == '\n') {
          newline = true;
          break;
        }
        bytes.write(b);
      }
    } catch (IOException e) {
      return new Result.Err<>(message(e));
    }
    String line = bytes.toString(StandardCharsets.UTF_8);
    if (newline && line.endsWith("\r")) {
      line = line.substring(0, line.length() - 1);
    }
    return new Result.Ok<>(line);
  }

  public static Result<String, String> readFile(String path) {
    Objects.requireNonNull(path, "path");
    try {
      return new Result.Ok<>(Files.readString(Path.of(path), StandardCharsets.UTF_8));
    } catch (IOException | InvalidPathException e) {
      return new Result.Err<>(message(e));
    }
  }

  public static Result<Unit, String> writeFile(String path, String content) {
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(content, "content");
    try {
      Files.writeString(Path.of(path), content, StandardCharsets.UTF_8);
      return new Result.Ok<>(Unit.INSTANCE);
    } catch (IOException | InvalidPathException e) {
      return new Result.Err<>(message(e));
    }
  }

  private static String message(Exception e) {
    return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
  }
}
