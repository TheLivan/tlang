package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E301_IMPURE_CALL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.TextEdit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AssertionTest {
  @Test
  void checksConditionsAndMessagesInAllBlocks() {
    var errors =
        Tlang.check(
            "demo.tl",
            """
        module demo
        fn check() { assert 1 }
        test "message" { assert true, 42 }
        """);
    assertEquals(2, errors.size(), errors.toString());
    assertEquals(E202_TYPE_MISMATCH, errors.getFirst().code());
    assertEquals(new Span(2, 21, 2, 22), errors.getFirst().span());
    assertEquals("Bool", errors.getFirst().expected());
    assertEquals(E202_TYPE_MISMATCH, errors.getLast().code());
    assertEquals(new Span(3, 31, 3, 33), errors.getLast().span());
    assertEquals("Str", errors.getLast().expected());
  }

  @Test
  void suggestsMarkingOnlyTheImpureTestAsIo() {
    String source =
        """
        module demo
        io fn log() {}
        test "quiet" { log() }
        """;
    var errors = Tlang.check("demo.tl", source);
    assertEquals(1, errors.size());
    var error = errors.getFirst();
    assertEquals(E301_IMPURE_CALL, error.code());
    assertEquals(new Span(3, 16, 3, 21), error.span());
    var edit = error.suggestedFixes().getFirst().edit();
    assertEquals(new TextEdit(new Span(3, 1, 3, 1), "io "), edit);
    assertEquals(
        List.of(), Tlang.check("demo.tl", source.replace("test ", edit.replacement() + "test ")));
  }

  @Test
  void rejectsDuplicateNamesWithinOneModule() {
    var errors = Tlang.check("demo.tl", "module demo\ntest \"a\" {}\nio test \"a\" {}");
    assertEquals(1, errors.size());
    assertEquals(E104_DUPLICATE_DECLARATION, errors.getFirst().code());
    assertEquals(new Span(3, 9, 3, 12), errors.getFirst().span());
    var escaped = Tlang.check("demo.tl", "module demo\ntest \"$\" {}\ntest \"\\$\" {}");
    assertEquals(E104_DUPLICATE_DECLARATION, escaped.getFirst().code());
  }

  @Test
  void keepsTestsOutOfOrdinaryBuilds(@TempDir Path dir) throws IOException {
    var file = dir.resolve("demo.tl");
    Files.writeString(
        file,
        """
        module demo
        pub fn f() { assert true }
        test "private check" { f() }
        """);
    var output = dir.resolve("classes");
    var generated = output.resolve("sources/demo.java");
    assertEquals(List.of(), Tlang.build(file, output));
    assertTrue(Files.readString(generated).contains("PowerAssert"));
    assertFalse(Files.readString(generated).contains("$test$"));
    assertEquals(List.of(), Tlang.buildTests(file, output));
    assertTrue(Files.readString(generated).contains("$test$"));
  }
}
