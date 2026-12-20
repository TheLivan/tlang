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
import tlang.runtime.TPanicException;

class BuildTest {
  @TempDir Path output;

  @Test
  void enforcesContractsForJavaCallersAndRecursiveCalls() throws Exception {
    var source =
        """
        module demo
        pub fn countdown(n: Int) -> Int
          requires n >= 0
          ensures result == 0
        {
          if n < 0 { panic("body must not run") }
          if n == 1 { return 1 }
          if n == 0 { 0 } else { countdown(n - 1) - 1 }
        }
        """;
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    try (var loader = loader()) {
      var method = loader.loadClass("demo").getMethod("countdown", long.class);
      assertEquals(0L, method.invoke(null, 0L));
      var pre = assertThrows(InvocationTargetException.class, () -> method.invoke(null, -1L));
      assertEquals(
          "Precondition failed: n >= 0",
          assertInstanceOf(TPanicException.class, pre.getCause()).getMessage());
      var post = assertThrows(InvocationTargetException.class, () -> method.invoke(null, 2L));
      assertEquals(
          "Postcondition failed: result == 0",
          assertInstanceOf(TPanicException.class, post.getCause()).getMessage());
    }
  }

  @Test
  void initializesConstantsThroughCallsPipesAndRecursiveFunctions() throws Exception {
    String source =
        """
        module demo
        pub let first: Str = read()
        pub let total: Int = 2 |> descend()
        fn read() -> Str { text }
        fn descend(n: Int) -> Int { if n == 0 { base } else { step(n - 1) } }
        fn step(n: Int) -> Int { descend(n) }
        let text: Str = "tlang"
        let base: Int = 42
        """;
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    try (var loader = loader()) {
      var demo = loader.loadClass("demo");
      assertEquals("tlang", demo.getField("first").get(null));
      assertEquals(42L, demo.getField("total").get(null));
    }
  }

  @Test
  void rejectsConstantCyclesIncludingOnesThroughCalls() {
    for (String value : List.of("a", "read()")) {
      String source =
          "module demo\nlet a: Int = b\nlet b: Int = " + value + "\nfn read() -> Int { a }";
      var errors = Tlang.check("demo.tl", source);
      assertEquals(1, errors.size(), errors.toString());
      var error = errors.getFirst();
      assertEquals(ErrorCode.E109_CYCLIC_CONSTANT, error.code());
      assertEquals(new Span(2, 5, 2, 6), error.span());
      assertTrue(error.message().contains("a -> b -> a"));
      assertTrue(error.suggestedFixes().isEmpty());
    }
  }

  @Test
  void snapshotsMutableReadsBeforeLaterOperandsArgumentsFieldsAndGuards() throws Exception {
    String source =
        """
        module demo
        record Pair { a: Int, b: Int }
        fn minus(a: Int, b: Int) -> Int { a - b }
        pub fn sum() -> Int {
          var x = 1
          x + { x = 10
            2 }
        }
        pub fn piped() -> Int {
          var x = 1
          x |> minus(if { x = 10 } == {} { 2 } else { 3 })
        }
        pub fn fields() -> Int {
          var x = 1
          Pair { b: x, a: { x = 10
            2 } }.b
        }
        pub fn guarded() -> Str {
          var x: Option[Int] = Some(1)
          match x {
            Some(_) if { x = None
              false } -> "guard"
            Some(_) -> "some"
            None -> "none"
          }
        }
        """;
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    try (var loader = loader()) {
      var demo = loader.loadClass("demo");
      assertEquals(3L, demo.getMethod("sum").invoke(null));
      assertEquals(-1L, demo.getMethod("piped").invoke(null));
      assertEquals(1L, demo.getMethod("fields").invoke(null));
      assertEquals("some", demo.getMethod("guarded").invoke(null));
    }
  }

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
  void mutableLoopsWhileAndEarlyReturnsRunCorrectly() throws Exception {
    String source =
        """
        module demo
        pub fn total(xs: List[Int]) -> Int {
          var acc = 0
          for x in xs {
            acc = acc + x
          }
          acc
        }
        pub fn countDown(n: Int) -> Int {
          var i = n
          var steps = 0
          while i > 0 && steps < 100 {
            i = i - 1
            steps = steps + 1
          }
          steps
        }
        pub fn firstEven(xs: List[Int]) -> Option[Int] {
          for x in xs {
            if x % 2 == 0 {
              return Some(x)
            }
          }
          None
        }
        pub fn describe(r: Result[Int, Str]) -> Option[Int] {
          let n = match r {
            Err(_) -> { return None }
            Ok(n) -> n
          }
          Some(n)
        }
        pub fn either(c: Bool) -> Int {
          if c { return 1 } else { return 2 }
        }
        pub fn allReturn(r: Result[Int, Str]) -> Int {
          match r {
            Ok(n) -> { return n }
            Err(_) -> { return 0 }
          }
        }
        pub fn boom() -> Int {
          panic("boom")
        }
        pub fn pipedPanic() -> Int {
          let _x: Int = "piped" |> panic()
          _x
        }
        pub fn assignPanic() -> Int {
          var _x = 0
          _x = panic("assigned")
          _x
        }
        """;
    var diagnostics = Tlang.build("demo.tl", source, output);
    assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    try (var loader = loader()) {
      var demo = loader.loadClass("demo");
      assertEquals(
          6L, demo.getMethod("total", TList.class).invoke(null, new TList<>(List.of(1L, 2L, 3L))));
      assertEquals(5L, demo.getMethod("countDown", long.class).invoke(null, 5L));
      assertEquals(0L, demo.getMethod("countDown", long.class).invoke(null, -3L));
      assertEquals(
          new Option.Some<>(4L),
          demo.getMethod("firstEven", TList.class)
              .invoke(null, new TList<>(List.of(1L, 3L, 4L, 6L))));
      assertEquals(
          new Option.None<>(),
          demo.getMethod("firstEven", TList.class).invoke(null, new TList<>(List.of(1L, 3L))));
      assertEquals(
          new Option.Some<>(7L),
          demo.getMethod("describe", Result.class).invoke(null, new Result.Ok<>(7L)));
      assertEquals(
          new Option.None<>(),
          demo.getMethod("describe", Result.class).invoke(null, new Result.Err<>("bad")));
      assertEquals(1L, demo.getMethod("either", boolean.class).invoke(null, true));
      assertEquals(2L, demo.getMethod("either", boolean.class).invoke(null, false));
      assertEquals(9L, demo.getMethod("allReturn", Result.class).invoke(null, new Result.Ok<>(9L)));
      assertEquals(
          0L, demo.getMethod("allReturn", Result.class).invoke(null, new Result.Err<>("bad")));
      var thrown =
          assertThrows(InvocationTargetException.class, () -> demo.getMethod("boom").invoke(null));
      var panic = assertInstanceOf(TPanicException.class, thrown.getCause());
      assertEquals("boom", panic.getMessage());
      var piped =
          assertThrows(
              InvocationTargetException.class, () -> demo.getMethod("pipedPanic").invoke(null));
      assertEquals("piped", assertInstanceOf(TPanicException.class, piped.getCause()).getMessage());
      var assigned =
          assertThrows(
              InvocationTargetException.class, () -> demo.getMethod("assignPanic").invoke(null));
      assertEquals(
          "assigned", assertInstanceOf(TPanicException.class, assigned.getCause()).getMessage());
    }
  }

  @Test
  void recordUpdatesAndGuardedMatchesExecuteCorrectly() throws Exception {
    String source =
        """
        module demo
        pub record Account { id: Str, balance: Int }
        enum Cache {
          Empty
          One(first: Str)
          Two(recent: Str, older: Str)
        }
        record Step { cache: Cache, count: Int }
        pub fn update(a: Account, delta: Int) -> Account {
          a with { balance: a.balance + delta }
        }
        pub fn classify(r: Result[Int, Str]) -> Int {
          match r {
            Ok(n) if n >= 1 && n <= 10 -> n
            Ok(_) -> { return -1 }
            _ if false -> 99
            Err(_) -> 0
          }
        }
        pub fn misses(keys: List[Str]) -> Int {
          var state = Step { cache: Cache.Empty, count: 0 }
          for key in keys {
            state = match state.cache {
              Cache.Empty -> Step { cache: Cache.One(key), count: state.count + 1 }
              Cache.One(first) if key == first -> state
              Cache.One(first) -> Step { cache: Cache.Two(key, first), count: state.count + 1 }
              Cache.Two(recent, _) if key == recent -> state
              Cache.Two(recent, older) if key == older -> state with { cache: Cache.Two(older, recent) }
              Cache.Two(recent, _) -> Step { cache: Cache.Two(key, recent), count: state.count + 1 }
            }
          }
          state.count
        }
        """;
    var diagnostics = Tlang.build("demo.tl", source, output);
    assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    try (var loader = loader()) {
      var demo = loader.loadClass("demo");
      var accountClass = loader.loadClass("demo$Account");
      var account = accountClass.getConstructor(String.class, long.class).newInstance("a", 100L);
      var updated = demo.getMethod("update", accountClass, long.class).invoke(null, account, 50L);
      assertEquals(
          accountClass.getConstructor(String.class, long.class).newInstance("a", 150L), updated);
      var classify = demo.getMethod("classify", Result.class);
      assertEquals(5L, classify.invoke(null, new Result.Ok<>(5L)));
      assertEquals(-1L, classify.invoke(null, new Result.Ok<>(50L)));
      assertEquals(0L, classify.invoke(null, new Result.Err<>("x")));
      assertEquals(
          3L,
          demo.getMethod("misses", TList.class)
              .invoke(null, new TList<>(List.of("a", "b", "a", "c", "a"))));
    }
  }

  @Test
  void stdIoFileOperationsRunFromIoFn() throws Exception {
    String source =
        """
        module demo
        import std.io
        pub io fn roundTrip(path: Str, text: Str) -> Result[Str, Str] {
          let _ = io.writeFile(path, text)?
          io.readFile(path)
        }
        """;
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    Path file = output.resolve("note.txt");
    try (var loader = loader()) {
      var demo = loader.loadClass("demo");
      assertEquals(
          new Result.Ok<>("hello"),
          demo.getMethod("roundTrip", String.class, String.class)
              .invoke(null, file.toString(), "hello"));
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
