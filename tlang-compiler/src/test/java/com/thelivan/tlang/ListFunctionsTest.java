package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E101_UNKNOWN_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E108_UNUSED_IMPORT;
import static com.thelivan.tlang.diag.ErrorCode.E201_TYPE_ANNOTATION_NEEDED;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E203_WRONG_ARITY;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ListFunctionsTest {
  @Test
  void checksSupportedPureListFunctions() {
    ok(
        """
        import std.list
        record Item { n: Int }
        fn f(xs: List[Int], items: List[Item]) -> Option[Int] {
          let empty: Bool = list.isEmpty(items)
          let count: Int = list.len(xs)
          let pushed: List[Int] = list.push(xs, count)
          let joined: List[Int] = list.concat(pushed, list.range(0, 3))
          let total: Int = list.sum(joined) + list.sum([])
          let first: Int = list.get(joined, 0)?
          if empty { None } else { Some(total + first) }
        }
        io fn main() {
          let _ = list.len([1, 2])
        }
        """);
  }

  @Test
  void infersEmptyListsFromExpectedTypesAndSecondArguments() {
    ok(
        """
        import std.list
        fn getEmpty() -> Option[Int] { list.get([], 0) }
        fn getNestedEmpty() -> Option[List[Int]] { list.get([[]], 0) }
        fn pushEmptyWithExpected() -> List[Int] { list.push([], 1) }
        fn concatBothEmpty() -> List[Int] { list.concat([], []) }
        fn inferFromSecondArgument() -> Int {
          let pushed = list.push([], 1)
          let paren = list.push(([]), 2)
          let leftEmpty = list.concat([], [3, 4])
          let rightEmpty = list.concat([5], [])
          let fromCall = list.get(list.push([], 6), 0)
          let n = match fromCall {
            Some(v) -> v
            None -> 0
          }
          list.sum(pushed) + list.sum(paren) + list.sum(leftEmpty) + list.sum(rightEmpty) + n
        }
        fn inferOptionFromSecondArgument() -> List[Option[Int]] {
          let opts = list.push([], Some(1))
          list.push(opts, None)
        }
        """);
  }

  @Test
  void preservesContextForOptionAndResultConstructors() {
    ok(
        """
        import std.list
        fn getNone() -> Option[Option[Int]] { list.get([None], 0) }
        fn getOk() -> Option[Result[Int, Str]] { list.get([Ok(1)], 0) }
        fn pushNone() -> List[Option[Int]] { list.push([], None) }
        fn pushOk() -> List[Result[Int, Str]] { list.push([], Ok(1)) }
        fn pushErrAndOk() -> List[Result[Int, Str]] { list.push([Err("bad")], Ok(1)) }
        fn pushNoneIntoKnown(xs: List[Option[Int]]) -> List[Option[Int]] {
          let ys = list.push(xs, None)
          ys
        }
        fn pushOkIntoKnown(xs: List[Result[Int, Str]]) -> List[Result[Int, Str]] {
          let ys = list.push(xs, Ok(1))
          ys
        }
        fn concatNone() -> List[Option[Int]] { list.concat([], [None]) }
        fn concatResults() -> List[Result[Int, Str]] { list.concat([Err("bad")], [Ok(1)]) }
        fn concatKnownWithNone(xs: List[Option[Int]]) -> List[Option[Int]] {
          let ys = list.concat(xs, [None])
          ys
        }
        fn okOfGetEmpty() -> Result[Option[Int], Str] { Ok(list.get([], 0)) }
        fn compareGetToNone(xs: List[Int]) -> Bool { list.get(xs, 0) == None }
        """);
  }

  @Test
  void deeplyParenthesizedEmptyListRespectsTheCheckerLimit() {
    String xs = "(".repeat(10_000) + "[]" + ")".repeat(10_000);
    var errors =
        Tlang.check(
            "demo.tl", "module demo\nimport std.list\nfn f() { let _ = list.push(" + xs + ", 1) }");
    assertEquals(1, errors.size());
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, errors.getFirst().code());
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
            fn f() -> Int { list.len([]) } | 26 | 28
            fn f() -> Bool { list.isEmpty([]) } | 31 | 33
            fn f() { let _ = list.get([], 0) } | 27 | 29
            fn f() { let _ = list.concat([], []) } | 30 | 32
            fn f() { let _ = list.push([], None) } | 32 | 36
            fn f() { let _ = list.push([], []) } | 32 | 34
            fn f() { let _ = list.concat([], [None]) } | 35 | 39
            """)
  void rejectsAmbiguousEmptyListsWithoutRepeatedDiagnostics(String function, int start, int end) {
    error("import std.list\n" + function, E201_TYPE_ANNOTATION_NEEDED, new Span(3, start, 3, end));
  }

  @Test
  void checksListImportsAndUnknownFunctions() {
    error(
        "import std.list\nimport std.str\nfn f() -> Int { str.len(\"ok\") }",
        E108_UNUSED_IMPORT,
        new Span(2, 8, 2, 16));
    error(
        "import std.list\nimport std.list\nfn f() -> Int { list.len([1]) }",
        E104_DUPLICATE_DECLARATION,
        new Span(3, 8, 3, 16));
    error("fn f() -> Int { list.len([1]) }", E101_UNKNOWN_SYMBOL, new Span(2, 17, 2, 25));
    error(
        "import std.list\nfn f() -> Int { list.unknown([1]) }",
        E101_UNKNOWN_SYMBOL,
        new Span(3, 17, 3, 29));
    error(
        "import std.list\nfn f() { let _ = list.unknown([1]) }",
        E101_UNKNOWN_SYMBOL,
        new Span(3, 18, 3, 30));
    error(
        "import std.list\nfn f() { let _ = list.map([1], 2) }",
        E202_TYPE_MISMATCH,
        new Span(3, 32, 3, 33));
    error(
        "import std.list\nfn f() { let _ = list.filter([1], 2) }",
        E202_TYPE_MISMATCH,
        new Span(3, 35, 3, 36));
    error(
        "import std.list\nfn f() { let _ = list.fold([1], 0, 2) }",
        E202_TYPE_MISMATCH,
        new Span(3, 36, 3, 37));
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
            fn f() -> Bool { list.isEmpty("a") } | 31 | 34
            fn f(xs: List[Int]) -> Option[Int] { list.get(xs, "0") } | 51 | 54
            fn f() -> List[Int] { list.push([1], "a") } | 38 | 41
            fn f() -> List[Str] { list.push([], 1) } | 37 | 38
            fn f(xs: List[Int]) -> List[Str] { list.push(xs, 1) } | 46 | 48
            fn f() -> List[Int] { list.push(1, 2) } | 33 | 34
            fn f() { let _ = list.concat([], 1) } | 34 | 35
            fn f() { let _ = list.concat(1, []) } | 30 | 31
            fn f(xs: List[Int], ys: List[Str]) -> List[Int] { list.concat(xs, ys) } | 67 | 69
            fn f(xs: List[Int], ys: List[Int]) -> List[Str] { list.concat(xs, ys) } | 63 | 65
            fn f() -> Int { list.sum(["a"]) } | 27 | 30
            fn f(xs: List[Str]) -> Int { list.sum(xs) } | 39 | 41
            fn f() -> List[Int] { list.range(0, true) } | 37 | 41
            fn f() -> List[Str] { list.range(0, 5) } | 23 | 39
            """)
  void checksWrongTypesWithoutRepeatedDiagnostics(String function, int start, int end) {
    error("import std.list\n" + function, E202_TYPE_MISMATCH, new Span(3, start, 3, end));
  }

  @Test
  void reportsExpectedAndActualTypes() {
    var nonList =
        error(
            "import std.list\nfn f() -> Int { list.len(1) }",
            E202_TYPE_MISMATCH,
            new Span(3, 26, 3, 27));
    assertEquals("List[T]", nonList.expected());
    assertEquals("Int", nonList.found());

    var getNonList =
        error(
            "import std.list\nfn f() -> Option[Int] { list.get(1, 0) }",
            E202_TYPE_MISMATCH,
            new Span(3, 34, 3, 35));
    assertEquals("List[Int]", getNonList.expected());
    assertEquals("Int", getNonList.found());

    var getWrongElement =
        error(
            "import std.list\nfn f(xs: List[Int]) -> Option[Str] { list.get(xs, 0) }",
            E202_TYPE_MISMATCH,
            new Span(3, 47, 3, 49));
    assertEquals("List[Str]", getWrongElement.expected());
    assertEquals("List[Int]", getWrongElement.found());

    var getWrongReturn =
        error(
            "import std.list\nfn f(xs: List[Int]) -> Int { list.get(xs, 0) }",
            E202_TYPE_MISMATCH,
            new Span(3, 30, 3, 45));
    assertEquals("Int", getWrongReturn.expected());
    assertEquals("Option[Int]", getWrongReturn.found());
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
            fn f() -> Int { list.len([1], 2) } | 17 | 33
            fn f() -> Option[Int] { list.get([1]) } | 25 | 38
            fn f() -> Option[Int] { list.get() } | 25 | 35
            fn f() -> List[Int] { list.push([1]) } | 23 | 37
            fn f() { let _ = list.push([]) } | 18 | 31
            fn f() { let _ = list.push([], 1, 2) } | 18 | 37
            fn f() -> List[Int] { list.concat([1]) } | 23 | 39
            fn f() { let _ = list.concat([]) } | 18 | 33
            fn f() -> Int { list.sum() } | 17 | 27
            fn f() -> List[Int] { list.range(1) } | 23 | 36
            """)
  void checksWrongArityAndSpans(String function, int start, int end) {
    error("import std.list\n" + function, E203_WRONG_ARITY, new Span(3, start, 3, end));
  }

  @Test
  void reportsExpectedAndActualArity() {
    var empty =
        error(
            "import std.list\nfn f() -> Bool { list.isEmpty() }",
            E203_WRONG_ARITY,
            new Span(3, 18, 3, 32));
    assertEquals("1", empty.expected());
    assertEquals("0", empty.found());
  }

  private static void ok(String source) {
    assertEquals(List.of(), Tlang.check("demo.tl", "module demo\n" + source + "\n"));
  }

  private static Diagnostic error(String source, ErrorCode code, Span span) {
    var diagnostics = Tlang.check("demo.tl", "module demo\n" + source + "\n");
    assertEquals(1, diagnostics.size(), diagnostics.toString());
    var error = diagnostics.getFirst();
    assertEquals(code, error.code());
    assertEquals(span, error.span());
    assertEquals("demo.tl", error.file());
    assertEquals(Severity.ERROR, error.severity());
    return error;
  }
}
