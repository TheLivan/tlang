package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E201_TYPE_ANNOTATION_NEEDED;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E208_NOT_EQUATABLE;
import static com.thelivan.tlang.diag.ErrorCode.E210_NOT_HASHABLE;
import static com.thelivan.tlang.diag.ErrorCode.E301_IMPURE_CALL;
import static com.thelivan.tlang.diag.ErrorCode.E302_MUTABLE_CAPTURE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.TextEdit;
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

class LambdaAndGenericsTest {
  @TempDir Path temp;

  @Test
  void buildsAndRunsLambdasListHofsAndClosures() throws Exception {
    String source =
        """
        module demo

        import std.list
        import std.str

        pub record Item { name: Str, price: Int }

        fn double(n: Int) -> Int {
          n * 2
        }

        pub fn itemNames(items: List[Item]) -> List[Str] {
          items |> list.map(fn(x) { x.name })
        }

        pub fn pipeline(offset: Int) -> Int {
          let base = offset + 1
          list.range(1, 6)
            |> list.filter(fn(x) { x % 2 == 1 })
            |> list.map(fn(x) { x + base })
            |> list.fold(0, fn(acc, x) { acc + x })
        }

        pub fn applyTwice(f: Fn(Int) -> Int, x: Int) -> Int {
          f(f(x))
        }

        pub fn useRefsAndInlineCalls() -> Int {
          let nums = [1, 2, 3] |> list.map(double)
          let trimmed = [" a ", " b "] |> list.map(str.trim)
          let direct = (fn(a: Int, b: Int) -> Int {
            var total = a
            total = total + b
            total
          })(10, 20)
          list.sum(nums) + list.len(trimmed) + direct + applyTwice(double, 3)
        }

        pub fn lambdaWithTry(xs: List[Str]) -> List[Result[Int, Str]] {
          xs |> list.map(fn(s) -> Result[Int, Str] {
            let n = str.parseInt(s)?
            Ok(n * 10)
          })
        }
        """;
    Path out = temp.resolve("out");
    assertEquals(List.of(), Tlang.build("demo.tl", source, out));
    try (var loader = new URLClassLoader(new URL[] {out.toUri().toURL()})) {
      Class<?> demo = loader.loadClass("demo");
      Class<?> itemClass = loader.loadClass("demo$Item");
      Object itemA = itemClass.getConstructor(String.class, long.class).newInstance("A", 500L);
      Object itemB = itemClass.getConstructor(String.class, long.class).newInstance("B", 200L);
      assertEquals(
          new TList<>(List.of("A", "B")),
          demo.getMethod("itemNames", TList.class)
              .invoke(null, new TList<>(List.of(itemA, itemB))));
      // odd numbers in [1..5] = [1, 3, 5]; + (10 + 1) = [12, 14, 16]; sum = 42
      assertEquals(42L, demo.getMethod("pipeline", long.class).invoke(null, 10L));
      // sum([2, 4, 6])=12 + len(["a", "b"])=2 + 30 + applyTwice(double, 3)=12 = 56
      assertEquals(56L, demo.getMethod("useRefsAndInlineCalls").invoke(null));
      assertEquals(
          new TList<>(List.of(new Result.Ok<>(20L), new Result.Err<>("Invalid Int"))),
          demo.getMethod("lambdaWithTry", TList.class)
              .invoke(null, new TList<>(List.of("2", "bad"))));
    }
  }

  @Test
  void allowsPureFnWhereIoFnExpectedAndRejectsImpureInPure() {
    String okSource =
        """
        module demo
        import std.io

        io fn run(f: IoFn(Str) -> Unit, msg: Str) {
          f(msg)
        }

        io fn main() {
          let pureFn: Fn(Str) -> Unit = fn(_s) {}
          run(pureFn, "ok")
          run(io.println, "printed")
          run(io fn(s) { io.println(s) }, "lambda")
        }
        """;
    assertEquals(List.of(), Tlang.check("demo.tl", okSource));

    // Passing IoFn where pure Fn is expected -> E301_IMPURE_CALL
    Diagnostic impureArg =
        onlyError(
            """
            module demo
            import std.io
            import std.list

            io fn main() {
              let _ = [1, 2] |> list.map(io fn(x) {
                io.println("${x}")
                x
              })
            }
            """,
            E301_IMPURE_CALL);
    assertEquals(new Span(6, 30, 9, 4), impureArg.span());

    // Calling io.println inside a pure lambda -> E301_IMPURE_CALL with suggestedFix
    Diagnostic impureInLambda =
        onlyError(
            """
            module demo
            import std.io

            io fn main() {
              let f = fn(s: Str) { io.println(s) }
              f("hi")
            }
            """,
            E301_IMPURE_CALL);
    assertEquals(new Span(5, 24, 5, 37), impureInLambda.span());
    assertFalse(impureInLambda.suggestedFixes().isEmpty());
    assertEquals(
        new TextEdit(new Span(5, 11, 5, 13), "io fn"),
        impureInLambda.suggestedFixes().getFirst().edit());

    // Calling IoFn value inside a pure function -> E301_IMPURE_CALL
    Diagnostic callIoFnInPure =
        onlyError(
            """
            module demo

            fn f(cb: IoFn(Int) -> Int) -> Int {
              cb(1)
            }
            """,
            E301_IMPURE_CALL);
    assertEquals(new Span(4, 3, 4, 8), callIoFnInPure.span());
  }

  @Test
  void rejectsMutableCaptureNonEquatableFnAndUnannotatedLambdaParams() {
    // E302_MUTABLE_CAPTURE on read
    Diagnostic readVar =
        onlyError(
            """
            module demo
            import std.list

            fn f() -> List[Int] {
              var offset = 1
              offset = 2
              [1, 2] |> list.map(fn(x) { x + offset })
            }
            """,
            E302_MUTABLE_CAPTURE);
    assertEquals(new Span(7, 34, 7, 40), readVar.span());

    // E302_MUTABLE_CAPTURE on assign
    Diagnostic assignVar =
        onlyError(
            """
            module demo
            import std.list

            fn f() -> List[Int] {
              var count = 0
              let out = [1, 2] |> list.map(fn(x) {
                count = 1
                x
              })
              let _ = count
              out
            }
            """,
            E302_MUTABLE_CAPTURE);
    assertEquals(new Span(7, 5, 7, 10), assignVar.span());

    // E208_NOT_EQUATABLE on Fn
    Diagnostic eqFn =
        onlyError(
            """
            module demo

            fn same(a: Fn(Int) -> Int, b: Fn(Int) -> Int) -> Bool {
              a == b
            }
            """,
            E208_NOT_EQUATABLE);
    assertEquals(new Span(4, 3, 4, 9), eqFn.span());

    // E210_NOT_HASHABLE on Map[Fn(...) -> ..., ...]
    onlyError(
        """
        module demo

        fn f(_m: Map[Fn(Int) -> Int, Str]) -> Int {
          0
        }
        """,
        E210_NOT_HASHABLE);

    // E201_TYPE_ANNOTATION_NEEDED on unannotated lambda parameter without expected type
    onlyError(
        """
        module demo

        fn f() {
          let _ = fn(x) { x }
        }
        """,
        E201_TYPE_ANNOTATION_NEEDED);
  }

  @Test
  void buildsAndRunsUserDefinedGenericRecordsEnumsAndFunctions() throws Exception {
    String source =
        """
        module demo

        pub record Box[T] { value: T }

        pub record Pair[A, B] { first: A, second: B }

        pub enum Maybe[T] {
          Nothing
          Just(value: T)
        }

        pub fn identity[T](x: T) -> T {
          x
        }

        pub fn mapBox[A, B](box: Box[A], f: Fn(A) -> B) -> Box[B] {
          Box { value: f(box.value) }
        }

        pub fn unwrapOr[T](m: Maybe[T], fallback: T) -> T {
          match m {
            Maybe.Just(v) -> v
            Maybe.Nothing -> fallback
          }
        }

        pub fn nothing[T]() -> Maybe[T] {
          Maybe.Nothing
        }

        pub fn demo() -> Int {
          let b = Box { value: 20 }
          let b2 = b with { value: 21 }
          let mapped = mapBox(b2, fn(x) { x * 2 })
          let pair = Pair { first: mapped.value, second: identity("ok") }
          let found = unwrapOr(Maybe.Just(pair.first), 0)
          let empty: Maybe[Int] = nothing()
          let fallback = unwrapOr(empty, 5)
          found + fallback
        }
        """;
    Path out = temp.resolve("generics-out");
    assertEquals(List.of(), Tlang.build("demo.tl", source, out));
    try (var loader = new URLClassLoader(new URL[] {out.toUri().toURL()})) {
      Class<?> demo = loader.loadClass("demo");
      assertEquals(47L, demo.getMethod("demo").invoke(null));
      assertEquals(
          new Option.Some<>(9L),
          new Option.Some<>(demo.getMethod("identity", Object.class).invoke(null, 9L)));
    }
  }

  @Test
  void checksGenericErrorsAndCrossModuleGenerics() throws Exception {
    // Missing type annotation for generic enum variant without payload
    onlyError(
        """
        module demo

        enum Maybe[T] {
          Nothing
          Just(value: T)
        }

        fn f() {
          let _ = Maybe.Nothing
        }
        """,
        E201_TYPE_ANNOTATION_NEEDED);

    // Hashability propagates through generic record instantiation
    onlyError(
        """
        module demo

        record Box[T] { value: T }

        fn f(_m: Map[Box[Float], Int]) -> Int {
          0
        }
        """,
        E210_NOT_HASHABLE);

    // Mismatched type argument across generic function parameters
    onlyError(
        """
        module demo

        fn pick[T](a: T, _b: T) -> T { a }

        fn f() -> Int {
          pick(1, "two")
        }
        """,
        E202_TYPE_MISMATCH);

    // Cross-module generic record, enum, and function
    Path project = temp.resolve("project");
    Files.createDirectories(project.resolve("app"));
    Files.writeString(
        project.resolve("app/box.tl"),
        """
        module app.box

        pub record Box[T] { value: T }

        pub fn mapBox[A, B](b: Box[A], f: Fn(A) -> B) -> Box[B] {
          Box { value: f(b.value) }
        }
        """);
    Files.writeString(
        project.resolve("app/main.tl"),
        """
        module app.main

        import app.box

        pub fn run() -> Str {
          let b = box.Box { value: 7 }
          let mapped = box.mapBox(b, fn(n) { "v=${n}" })
          mapped.value
        }
        """);
    Path out = temp.resolve("project-out");
    assertEquals(List.of(), Tlang.build(project, out));
    try (var loader = new URLClassLoader(new URL[] {out.toUri().toURL()})) {
      Class<?> main = loader.loadClass("app.main");
      assertEquals("v=7", main.getMethod("run").invoke(null));
    }
  }

  @Test
  void formatsAndOutlinesLambdasFnTypesAndGenerics() throws Exception {
    String source =
        """
        module demo

        import std.list

        pub record Box[T] { value: T }

        pub enum Maybe[T] {
          Nothing
          Just(value: T)
        }

        pub fn mapBox[A, B](b: Box[A], f: Fn(A) -> B) -> Box[B] {
          let _ = [1] |> list.map(fn(x) { x + 1 })
          Box { value: f(b.value) }
        }
        """;
    Path file = temp.resolve("demo.tl");
    Files.writeString(file, source);
    assertEquals(List.of(), Tlang.check(file));
    var formatted = SourceFormatter.format(file, true);
    assertEquals(List.of(), formatted.diagnostics());
    assertEquals(List.of(), formatted.changed());

    var outline = SourceContext.outline(file, true);
    assertEquals(List.of(), outline.diagnostics());
    String rendered = outline.modules().getFirst().toString();
    assertTrue(rendered.contains("pub record Box[T] { value: T }"), rendered);
    assertTrue(rendered.contains("pub enum Maybe[T] { Nothing | Just(value: T) }"), rendered);
    assertTrue(
        rendered.contains("pub fn mapBox[A, B](b: Box[A], f: Fn(A) -> B) -> Box[B]"), rendered);
  }

  @Test
  void infersGenericCallsThroughNestedExpressionsAndLateArguments() throws Exception {
    String source =
        """
        module demo
        import std.list

        fn consume[T](xs: List[T]) -> Int {
          list.len(xs)
        }

        fn isPresent[T](opt: Option[T]) -> Bool {
          match opt {
            Some(_) -> true
            None -> false
          }
        }

        fn apply[A, B](f: Fn(A) -> B, x: A) -> B {
          f(x)
        }

        pub fn run() -> Int {
          let n = consume(list.map([1, 2, 3], fn(x) { x + 1 }))
          let ok = isPresent(Some(1))
          let v = apply(fn(x) { x * 2 }, 10)
          if ok { n + v } else { 0 }
        }
        """;
    Path out = temp.resolve("infer-out");
    assertEquals(List.of(), Tlang.build("demo.tl", source, out));
    try (var loader = new URLClassLoader(new URL[] {out.toUri().toURL()})) {
      assertEquals(23L, loader.loadClass("demo").getMethod("run").invoke(null));
    }
  }

  @Test
  void enforcesEquatableAndHashableAcrossGenericInstantiations() throws Exception {
    // Valid generic equality and Map/Set usage with concrete hashable/equatable types
    String okSource =
        """
        module demo
        import std.map

        pub record Cache[K, V] { data: Map[K, V] }

        fn same[T](a: T, b: T) -> Bool { a == b }

        fn wrapSame[T](a: T, b: T) -> Bool { same(a, b) }

        fn countKeys[K, V](m: Map[K, V]) -> Int { map.len(m) }

        fn single[K, V](k: K, v: V) -> Map[K, V] { #{k: v} }

        pub fn run() -> Int {
          let m = single("a", 1)
          let c = Cache { data: m }
          if wrapSame(1, 1) { countKeys(c.data) } else { 0 }
        }
        """;
    Path out = temp.resolve("constraints-out");
    assertEquals(List.of(), Tlang.build("demo.tl", okSource, out));
    try (var loader = new URLClassLoader(new URL[] {out.toUri().toURL()})) {
      assertEquals(1L, loader.loadClass("demo").getMethod("run").invoke(null));
    }

    // Transitive generic == with Fn -> E208_NOT_EQUATABLE
    onlyError(
        """
        module demo

        fn same[T](a: T, b: T) -> Bool { a == b }
        fn wrapSame[T](a: T, b: T) -> Bool { same(a, b) }

        fn bad(f: Fn(Int) -> Int, g: Fn(Int) -> Int) -> Bool {
          wrapSame(f, g)
        }
        """,
        E208_NOT_EQUATABLE);

    // Generic Map function instantiated with Float key -> E210_NOT_HASHABLE
    onlyError(
        """
        module demo

        fn single[K, V](k: K, v: V) -> Map[K, V] { #{k: v} }

        fn bad() {
          let _ = single(1.5, "x")
        }
        """,
        E210_NOT_HASHABLE);

    // Generic record with Map[K, V] field instantiated with Float -> E210_NOT_HASHABLE
    onlyError(
        """
        module demo

        record Cache[K, V] { data: Map[K, V] }

        fn bad(_c: Cache[Float, Int]) -> Int { 0 }
        """,
        E210_NOT_HASHABLE);
  }

  @Test
  void rejectsBuiltinShadowingTypeParamsAndAvoidsDuplicateLambdaErrors() {
    // Type parameters cannot shadow built-ins (no crash / invalid Java)
    assertFalse(
        Tlang.check(
                "demo.tl",
                """
                module demo
                fn f[List](x: List) -> List {
                  let ys: List = [x]
                  let _ = ys
                  x
                }
                """)
            .isEmpty());
    onlyError(
        """
        module demo
        fn id[Int](x: Int) -> Int { x }
        """,
        com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION);

    // Single E202 on lambda param type mismatch (no duplicate on whole lambda)
    onlyError(
        """
        module demo
        fn f() {
          let _g: Fn(Int) -> Int = fn(_x: Str) { 1 }
        }
        """,
        E202_TYPE_MISMATCH);

    // Single E202 on lambda arity mismatch (no E201 spam on unannotated params)
    onlyError(
        """
        module demo
        fn f() {
          let _g: Fn(Int) -> Int = fn(x, y) { x + y }
        }
        """,
        E202_TYPE_MISMATCH);
  }

  @Test
  void supportsZeroToFourParamFnTypesAndRejectsMoreThanFour() throws Exception {
    String source =
        """
        module demo

        fn call0(f: Fn() -> Int) -> Int { f() }
        fn call4(f: Fn(Int, Int, Int, Int) -> Int) -> Int { f(1, 2, 3, 4) }

        pub fn run() -> Int {
          call0(fn() { 10 }) + call4(fn(a, b, c, d) { a + b + c + d })
        }
        """;
    Path out = temp.resolve("arity-out");
    assertEquals(List.of(), Tlang.build("demo.tl", source, out));
    try (var loader = new URLClassLoader(new URL[] {out.toUri().toURL()})) {
      assertEquals(20L, loader.loadClass("demo").getMethod("run").invoke(null));
    }

    onlyError(
        """
        module demo
        fn bad(_f: Fn(Int, Int, Int, Int, Int) -> Int) -> Int { 0 }
        """,
        com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR);
  }

  private static Diagnostic onlyError(String source, ErrorCode code) {
    var diagnostics = Tlang.check("demo.tl", source);
    assertEquals(1, diagnostics.size(), diagnostics.toString());
    assertEquals(code, diagnostics.getFirst().code(), diagnostics.toString());
    return diagnostics.getFirst();
  }
}
