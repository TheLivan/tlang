package com.thelivan.tlang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tlang.runtime.Option;
import tlang.runtime.Result;
import tlang.runtime.TList;

class BuildTest {
  @TempDir Path output;

  @Test
  void emitsTypedListsAndNestedEmptyLists() throws Exception {
    var source =
        """
        module demo
        pub fn values() -> List[List[Int]] {
          let pair = [1, 2]
          [[], pair]
        }
        pub fn options() -> List[Option[Int]] { [None, Some(1)] }
        """;
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    try (var loader = loader()) {
      var demo = loader.loadClass("demo");
      assertEquals(
          new TList<>(List.of(new TList<>(List.of()), new TList<>(List.of(1L, 2L)))),
          demo.getMethod("values").invoke(null));
      assertEquals("[None, Some(1)]", demo.getMethod("options").invoke(null).toString());
    }
  }

  @Test
  void mapsEachPipelineStepToItsOwnCall() throws IOException {
    String source =
        """
        module demo
        import std.str
        fn size(s: Str) -> Int {
          s
            |> str.trim()
            |> str.len()
        }
        """;
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    var lines = Files.readAllLines(output.resolve("sources/demo.java.map.tsv"));
    assertTrue(lines.stream().anyMatch(line -> line.endsWith("\t5\t8\t5\t18")));
    assertTrue(lines.stream().anyMatch(line -> line.endsWith("\t6\t8\t6\t17")));
  }

  @Test
  void checkedArithmeticAndSourceLocations() throws Exception {
    String source =
        """
        module sample.math
        pub fn add(a: Int, b: Int) -> Int {
          a + b
        }
        pub fn price() -> Str { "\\\\$5 or \\$6" }
        pub fn safe(x: Int) -> Bool { x == 0 || 12 / x > 0 }
        """;
    assertTrue(Tlang.build("math.tl", source, output).isEmpty());
    try (var loader = loader()) {
      var math = loader.loadClass("sample.math");
      assertEquals("\\$5 or $6", math.getMethod("price").invoke(null));
      var add = math.getMethod("add", long.class, long.class);
      assertEquals(42L, add.invoke(null, 39L, 3L));
      assertEquals(true, math.getMethod("safe", long.class).invoke(null, 0L));
      var thrown =
          assertThrows(InvocationTargetException.class, () -> add.invoke(null, Long.MAX_VALUE, 1L));
      var cause = assertInstanceOf(ArithmeticException.class, thrown.getCause());
      int line =
          java.util.Arrays.stream(cause.getStackTrace())
              .filter(frame -> frame.getClassName().equals("sample.math"))
              .findFirst()
              .orElseThrow()
              .getLineNumber();
      var map = Files.readAllLines(output.resolve("sources/sample/math.java.map.tsv"));
      assertTrue(map.contains(line + "\t5\t3\t3\t3\t8"), map.toString());
    }
  }

  @Test
  void genericPatternsAndRecordConstruction() throws Exception {
    String source =
        """
        module demo
        record Pair { a: Int, b: Str }
        pub fn value(r: Result[Int, Str]) -> Option[Int] {
          match r {
            Ok(x) -> Some(Pair { b: "value", a: x }.a)
            Err(_) -> None
          }
        }
        pub fn nested() -> Int {
          let a = { let x = 1
            x }
          let b = { let x = 2
            x }
          a + b
        }
        """;
    var diagnostics = Tlang.build("demo.tl", source, output);
    assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    try (var loader = loader()) {
      var module = loader.loadClass("demo");
      var value = module.getMethod("value", Result.class);
      assertEquals(new Option.Some<>(7L), value.invoke(null, new Result.Ok<>(7L)));
      assertEquals(new Option.None<>(), value.invoke(null, new Result.Err<>("error")));
      assertEquals(3L, module.getMethod("nested").invoke(null));
    }
  }

  @Test
  void todoInSuggestedArmIsAllowedOnlyDuringCheck() throws IOException {
    String source = "module demo\nfn f(v: Option[Int]) -> Int { match v { None -> 0 } }";
    var edit = Tlang.check("demo.tl", source).getFirst().suggestedFixes().getFirst().edit();
    String patched =
        new StringBuilder(source)
            .insert(source.indexOf('\n') + edit.span().startCol(), edit.replacement())
            .toString();
    var warning = Tlang.check("demo.tl", patched).getFirst();
    assertEquals(ErrorCode.W401, warning.code());
    assertEquals(Severity.WARNING, warning.severity());
    var error = Tlang.build("demo.tl", patched, output).getFirst();
    assertEquals(ErrorCode.E401_TODO_IN_BUILD, error.code());
    assertEquals(new Span(3, 12, 3, 18), error.span());
    assertEquals(warning.span(), error.span());
    assertTrue(error.suggestedFixes().isEmpty());
    assertFalse(Files.exists(output.resolve("sources")));
  }

  @Test
  void malformedLocalTypeIsADiagnostic() {
    var errors = Tlang.check("demo.tl", "module demo\nfn f() { let _ : Result = Ok(1) }");
    assertEquals(ErrorCode.E203_WRONG_ARITY, errors.getFirst().code());
  }

  private URLClassLoader loader() throws IOException {
    return new URLClassLoader(
        new URL[] {output.toUri().toURL()}, Thread.currentThread().getContextClassLoader());
  }
}
