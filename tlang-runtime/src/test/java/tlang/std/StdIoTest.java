package tlang.std;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tlang.runtime.Result;
import tlang.runtime.Unit;

class StdIoTest {
  @TempDir Path dir;

  @Test
  @SuppressWarnings("PMD.CloseResource") // System.out is restored, not closed
  void printsToStandardOut() {
    PrintStream original = System.out;
    var out = new ByteArrayOutputStream();
    try (var stream = new PrintStream(out, true, StandardCharsets.UTF_8)) {
      System.setOut(stream);
      assertEquals(Unit.INSTANCE, StdIo.print("hi"));
      assertEquals(Unit.INSTANCE, StdIo.println(" there"));
      assertEquals("hi there" + System.lineSeparator(), out.toString(StandardCharsets.UTF_8));
    } finally {
      System.setOut(original);
    }
  }

  @Test
  @SuppressWarnings("PMD.CloseResource") // System.in is restored, not closed
  void readsLinesAndReportsEof() throws IOException {
    InputStream original = System.in;
    try (var in =
        new ByteArrayInputStream("first\r\nsecond\n🌍\ntail".getBytes(StandardCharsets.UTF_8))) {
      System.setIn(in);
      assertEquals(new Result.Ok<>("first"), StdIo.readLine());
      assertEquals(new Result.Ok<>("second"), StdIo.readLine());
      assertEquals(new Result.Ok<>("🌍"), StdIo.readLine());
      assertEquals(new Result.Ok<>("tail"), StdIo.readLine());
      assertEquals(new Result.Err<>("EOF"), StdIo.readLine());
      assertEquals(new Result.Err<>("EOF"), StdIo.readLine());
    } finally {
      System.setIn(original);
    }
  }

  @Test
  void writesAndReadsUtf8Files() throws IOException {
    Path file = dir.resolve("greeting.txt");
    String content = "héllo 🌍\nsecond line\n";
    assertEquals(new Result.Ok<>(Unit.INSTANCE), StdIo.writeFile(file.toString(), content));
    assertEquals(new Result.Ok<>(content), StdIo.readFile(file.toString()));
    assertEquals(content, Files.readString(file, StandardCharsets.UTF_8));
  }

  @Test
  void missingFileReturnsErr() {
    assertInstanceOf(Result.Err.class, StdIo.readFile(dir.resolve("missing.txt").toString()));
  }

  @Test
  void writingToDirectoryReturnsErr() {
    assertInstanceOf(Result.Err.class, StdIo.writeFile(dir.toString(), "x"));
  }
}
