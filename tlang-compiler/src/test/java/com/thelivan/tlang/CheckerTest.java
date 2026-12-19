package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E003_SEMICOLON_FORBIDDEN;
import static com.thelivan.tlang.diag.ErrorCode.E101_UNKNOWN_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E102_UNKNOWN_MODULE;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E106_SHADOWED_BINDING;
import static com.thelivan.tlang.diag.ErrorCode.E107_UNUSED_BINDING;
import static com.thelivan.tlang.diag.ErrorCode.E108_UNUSED_IMPORT;
import static com.thelivan.tlang.diag.ErrorCode.E201_TYPE_ANNOTATION_NEEDED;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E203_WRONG_ARITY;
import static com.thelivan.tlang.diag.ErrorCode.E204_NON_EXHAUSTIVE_MATCH;
import static com.thelivan.tlang.diag.ErrorCode.E205_UNREACHABLE_ARM;
import static com.thelivan.tlang.diag.ErrorCode.E206_INVALID_TRY_OPERATOR;
import static com.thelivan.tlang.diag.ErrorCode.E207_UNUSED_VALUE;
import static com.thelivan.tlang.diag.ErrorCode.E209_IMPLICIT_STR_CONCAT;
import static com.thelivan.tlang.diag.ErrorCode.E301_IMPURE_CALL;
import static com.thelivan.tlang.diag.ErrorCode.E304_ASSIGN_TO_IMMUTABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.TextEdit;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CheckerTest {
  @Test
  void checksNamesAndEffectsInInterpolations() {
    error("fn f() -> Str { \"${missing}\" }", E101_UNKNOWN_SYMBOL, new Span(2, 20, 2, 27));
    error(
        "fn f() -> Str { \"${read()}\" }\nio fn read() -> Int { 1 }",
        E301_IMPURE_CALL,
        new Span(2, 20, 2, 26));
  }

  @Test
  void suggestsInterpolationForImplicitConcatenation() {
    var d =
        error(
            "fn f(n: Int) -> Str { \"Total: \" + n }",
            E209_IMPLICIT_STR_CONCAT,
            new Span(2, 35, 2, 36));
    assertEquals("Str", d.expected());
    assertEquals("Int", d.found());
    assertEquals(
        new TextEdit(new Span(2, 23, 2, 36), "\"Total: ${n}\""),
        d.suggestedFixes().getFirst().edit());
  }

  @Test
  void interpolationFixPreservesCommentsAndUnicodeColumns() {
    var d =
        Tlang.check("demo.tl", "module demo\r\nfn f() -> Str { \"🌍\" /* note */ + (1 +\r\n2) }")
            .getFirst();
    assertEquals(E209_IMPLICIT_STR_CONCAT, d.code());
    assertEquals(new TextEdit(d.span(), "\"${(1 +\n2)}\""), d.suggestedFixes().getFirst().edit());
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

  @Test
  void suggestsNearbyNames() {
    var d = error("fn f(x: Int) -> Int { xx + x }", E101_UNKNOWN_SYMBOL, new Span(2, 23, 2, 25));
    assertEquals(List.of("x"), d.candidates());
  }

  @Test
  void checksStringImportsIndependentlyOfIo() {
    error(
        "import std.str\nimport std.io\nio fn main() { io.println(\"ok\") }",
        E108_UNUSED_IMPORT,
        new Span(2, 8, 2, 15));
    error(
        "import std.str\nimport std.str\nfn f() -> Str { str.fromInt(1) }",
        E104_DUPLICATE_DECLARATION,
        new Span(3, 8, 3, 15));
    error("fn f(n: Int) -> Str { str.fromInt(n) }", E101_UNKNOWN_SYMBOL, new Span(2, 23, 2, 34));
    error(
        "import std.str\nfn f(n: Int) -> Str { str.unknown(n) }",
        E101_UNKNOWN_SYMBOL,
        new Span(3, 23, 3, 34));
  }

  @Test
  void checksStringSignaturesWithoutCoercion() {
    error(
        "import std.str\nfn f() -> Str { str.fromInt(true) }",
        E202_TYPE_MISMATCH,
        new Span(3, 29, 3, 33));
    error(
        "import std.str\nfn f() -> Str { str.join([\"a\", 1], \",\") }",
        E202_TYPE_MISMATCH,
        new Span(3, 32, 3, 33));
    error("import std.str\nfn f() -> Int { str.len() }", E203_WRONG_ARITY, new Span(3, 17, 3, 26));
    error(
        "import std.io\nio fn main() { io.println(1) }",
        E202_TYPE_MISMATCH,
        new Span(3, 27, 3, 28));
  }

  @Test
  void checksPipeInputsAndPointsAtTheFailingStep() {
    error(
        "import std.str\nfn f() -> Int { 42 |> str.len() }",
        E202_TYPE_MISMATCH,
        new Span(3, 17, 3, 19));
    var arity =
        error(
            "import std.str\nfn f() -> Str { 1 |> str.fromInt(2) }",
            E203_WRONG_ARITY,
            new Span(3, 22, 3, 36));
    assertEquals("2", arity.found());
    var effect =
        error(
            "import std.io\nfn f() { \"x\" |> io.println() }",
            E301_IMPURE_CALL,
            new Span(3, 17, 3, 29));
    assertEquals(
        new TextEdit(new Span(3, 1, 3, 3), "io fn"), effect.suggestedFixes().getFirst().edit());
  }

  @Test
  void unknownImport() {
    error("import std.unknown", E102_UNKNOWN_MODULE, new Span(2, 8, 2, 19));
  }

  @Test
  void duplicateDeclaration() {
    error("record A {}\nrecord A {}", E104_DUPLICATE_DECLARATION, new Span(3, 8, 3, 9));
  }

  @Test
  void shadowedParameter() {
    error("fn f(x: Int) -> Int { let x = 1\nx }", E106_SHADOWED_BINDING, new Span(2, 27, 2, 28));
  }

  @Test
  void unusedParameter() {
    error("fn f(x: Int) {}", E107_UNUSED_BINDING, new Span(2, 6, 2, 7));
  }

  @Test
  void unusedImport() {
    error("import std.io", E108_UNUSED_IMPORT, new Span(2, 8, 2, 14));
  }

  @Test
  void listsNeedOneElementType() {
    error("fn f() { let _ = [] }", E201_TYPE_ANNOTATION_NEEDED, new Span(2, 18, 2, 20));
    error("fn f() { let _ = [1, true] }", E202_TYPE_MISMATCH, new Span(2, 22, 2, 26));
  }

  @Test
  void noneRequiresContext() {
    error("fn f() { let _ = None }", E201_TYPE_ANNOTATION_NEEDED, new Span(2, 18, 2, 22));
  }

  @Test
  void wrongReturnType() {
    var d = error("fn f() -> Int { true }", E202_TYPE_MISMATCH, new Span(2, 17, 2, 21));
    assertEquals("Int", d.expected());
    assertEquals("Bool", d.found());
  }

  @Test
  void wrongArity() {
    error("fn f() { f(1) }", E203_WRONG_ARITY, new Span(2, 10, 2, 14));
  }

  @Test
  void missingCaseSuggestsAnArmBeforeClosingBrace() {
    var d =
        error(
            "fn f(v: Option[Int]) -> Int { match v { None -> 0 } }",
            E204_NON_EXHAUSTIVE_MATCH,
            new Span(2, 31, 2, 52));
    assertEquals(List.of("Some"), d.candidates());
    assertEquals(
        new TextEdit(new Span(2, 51, 2, 51), "\nSome(_) -> todo()\n"),
        d.suggestedFixes().getFirst().edit());
  }

  @Test
  void wildcardMakesLaterArmUnreachable() {
    error(
        "fn f(v: Option[Int]) -> Int { match v { _ -> 0\nNone -> 1 } }",
        E205_UNREACHABLE_ARM,
        new Span(3, 1, 3, 5));
  }

  @Test
  void propagationMustMatchResult() {
    error("fn f(x: Option[Int]) -> Int { x? }", E206_INVALID_TRY_OPERATOR, new Span(2, 31, 2, 33));
  }

  @Test
  void requiresExplicitDiscard() {
    var d = error("fn f() -> Int { 1\n2 }", E207_UNUSED_VALUE, new Span(2, 17, 2, 18));
    assertEquals(
        new TextEdit(new Span(2, 17, 2, 17), "let _ = "), d.suggestedFixes().getFirst().edit());
  }

  @Test
  void immutableBindingsCannotBeAssigned() {
    error(
        "fn f() -> Int {\n  let x = 0\n  x = 1\n  x\n}",
        E304_ASSIGN_TO_IMMUTABLE,
        new Span(4, 3, 4, 4));
    error("fn f(x: Int) -> Int {\n  x = 1\n  x\n}", E304_ASSIGN_TO_IMMUTABLE, new Span(3, 3, 3, 4));
    error(
        "fn f(xs: List[Int]) {\n  for x in xs {\n    x = 1\n    let _ = x\n  }\n}",
        E304_ASSIGN_TO_IMMUTABLE,
        new Span(4, 5, 4, 6));
  }

  @Test
  void writingAVariableDoesNotCountAsRead() {
    error("fn f() {\n  var x = 0\n  x = 1\n}", E107_UNUSED_BINDING, new Span(3, 7, 3, 8));
    assertTrue(Tlang.check("demo.tl", "module demo\nfn f() {\n  return\n}\n").isEmpty());
  }

  @Test
  void loopsRequireListAndBool() {
    error(
        "fn f() {\n  for x in 1 {\n    let _ = x\n  }\n}",
        E202_TYPE_MISMATCH,
        new Span(3, 12, 3, 13));
    error(
        "fn f() {\n  while 1 {\n    let _ = 0\n  }\n}", E202_TYPE_MISMATCH, new Span(3, 9, 3, 10));
  }

  @Test
  void returnsAndPanicsAreChecked() {
    error("fn f() -> Int {\n  return \"x\"\n}", E202_TYPE_MISMATCH, new Span(3, 10, 3, 13));
    error("fn f() -> Int {\n  return\n}", E202_TYPE_MISMATCH, new Span(3, 3, 3, 9));
    error("fn f() { panic() }", E203_WRONG_ARITY, new Span(2, 10, 2, 17));
    error("fn f() { panic(1) }", E202_TYPE_MISMATCH, new Span(2, 16, 2, 17));
  }

  @Test
  void divergingBranchesInferFromOtherArms() {
    assertTrue(
        Tlang.check(
                "demo.tl",
                """
                module demo
                fn first(r: Result[Int, Str]) -> Option[Int] {
                  let n = match r {
                    Err(_) -> { return None }
                    Ok(n) -> n
                  }
                  Some(n)
                }
                """)
            .isEmpty());
    assertTrue(
        Tlang.check(
                "demo.tl",
                """
                module demo
                fn maybe(c: Bool) -> Option[Int] {
                  if c { return None }
                  Some(1)
                }
                fn choose(c: Bool) -> Option[Int] {
                  if c { return None } else { Some(1) }
                }
                """)
            .isEmpty());
  }

  @Test
  void checksRecordUpdates() {
    assertTrue(
        Tlang.check(
                "demo.tl",
                """
                module demo
                record Account { id: Str, balance: Int }
                fn deposit(a: Account, n: Int) -> Account {
                  a with { balance: a.balance + n }
                }
                fn copy(a: Account) -> Account { a with {} }
                """)
            .isEmpty());
    error("fn f(n: Int) -> Int { n with { x: 1 } }", E202_TYPE_MISMATCH, new Span(2, 23, 2, 24));
    error(
        "record R { a: Int }\nfn f(r: R) -> R { r with { missing: 1 } }",
        E101_UNKNOWN_SYMBOL,
        new Span(3, 28, 3, 35));
    error(
        "record R { a: Int }\nfn f(r: R) -> R { r with { a: 1, a: 2 } }",
        E104_DUPLICATE_DECLARATION,
        new Span(3, 34, 3, 35));
    error(
        "record R { a: Int }\nfn f(r: R) -> R { r with { a: \"bad\" } }",
        E202_TYPE_MISMATCH,
        new Span(3, 31, 3, 36));
  }

  @Test
  void checksMatchGuardTypesExhaustivenessAndReachability() {
    error(
        "fn f(v: Option[Int]) -> Int { match v {\n  Some(n) if n > 0 -> n\n  None -> 0\n} }",
        E204_NON_EXHAUSTIVE_MATCH,
        new Span(2, 31, 5, 2));
    error(
        "fn f(v: Option[Int]) -> Int { match v {\n  Some(n) if n -> n\n  _ -> 0\n} }",
        E202_TYPE_MISMATCH,
        new Span(3, 14, 3, 15));
    error(
        "fn f(v: Option[Int]) -> Int { match v {\n  Some(n) -> n\n  Some(m) if m > 0 -> m\n  None -> 0\n} }",
        E205_UNREACHABLE_ARM,
        new Span(4, 3, 4, 7));
    assertTrue(
        Tlang.check(
                "demo.tl",
                """
                module demo
                fn f(v: Option[Int]) -> Int {
                  match v {
                    Some(n) if n > 10 -> n
                    Some(n) if n > 0 -> n + 1
                    Some(_) -> 0
                    None -> -1
                  }
                }
                """)
            .isEmpty());
  }

  @Test
  void pureCannotCallImpure() {
    var d = error("io fn log() {}\nfn f() { log() }", E301_IMPURE_CALL, new Span(3, 10, 3, 15));
    assertEquals(new TextEdit(new Span(3, 1, 3, 3), "io fn"), d.suggestedFixes().getFirst().edit());
    error(
        "import std.io\nfn f() -> Result[Str, Str] { io.readFile(\"a.txt\") }",
        E301_IMPURE_CALL,
        new Span(3, 30, 3, 50));
  }

  @Test
  void detectsEffectsInNestedCallsAndForwardReferences() {
    error(
        "fn f() -> Int { 1 + read() }\nio fn read() -> Int { 1 }",
        E301_IMPURE_CALL,
        new Span(2, 21, 2, 27));
  }

  static Stream<Arguments> suggestedFixCases() {
    return Stream.of(
        Arguments.of(E003_SEMICOLON_FORBIDDEN, "module demo\nfn f() -> Int { 42; }\n"),
        Arguments.of(
            E204_NON_EXHAUSTIVE_MATCH,
            "module demo\nfn f(v: Option[Int]) -> Int { match v { None -> 0 } }\n"),
        Arguments.of(E207_UNUSED_VALUE, "module demo\nfn f() -> Int { 1\n2 }\n"),
        Arguments.of(
            E209_IMPLICIT_STR_CONCAT, "module demo\nfn f(n: Int) -> Str { \"Total: \" + n }\n"),
        Arguments.of(
            E209_IMPLICIT_STR_CONCAT,
            "module demo\r\nfn f() -> Str { \"🌍\" /* note */ + (1 +\r\n2) }"),
        Arguments.of(
            E209_IMPLICIT_STR_CONCAT, "module demo\nfn f(s: Str, n: Int) -> Str { s + n }\n"),
        Arguments.of(E301_IMPURE_CALL, "module demo\nio fn log() {}\nfn f() { log() }\n"),
        Arguments.of(
            E301_IMPURE_CALL, "module demo\nimport std.io\nfn f() { \"x\" |> io.println() }\n"));
  }

  @ParameterizedTest
  @MethodSource("suggestedFixCases")
  void applyingSuggestedFixResolvesTheError(ErrorCode expected, String source) {
    var diagnostics = Tlang.check("demo.tl", source);
    var diagnostic =
        diagnostics.stream().filter(d -> d.code() == expected).findFirst().orElseThrow();
    assertFalse(diagnostic.suggestedFixes().isEmpty(), "Missing fix for " + expected);
    String patched = apply(source, diagnostic.suggestedFixes().getFirst().edit());
    var remainingErrors =
        Tlang.check("demo.tl", patched).stream()
            .filter(d -> d.severity() == Severity.ERROR)
            .toList();
    assertEquals(List.of(), remainingErrors, "Patched source still failed:\n" + patched);
  }

  private static String apply(String source, TextEdit edit) {
    int start = offsetOf(source, edit.span().startLine(), edit.span().startCol());
    int end = offsetOf(source, edit.span().endLine(), edit.span().endCol());
    return source.substring(0, start) + edit.replacement() + source.substring(end);
  }

  private static int offsetOf(String source, int targetLine, int targetCol) {
    int line = 1;
    int col = 1;
    int offset = 0;
    while (offset < source.length() && (line < targetLine || col < targetCol)) {
      int ch = source.codePointAt(offset);
      offset += Character.charCount(ch);
      if (ch == '\r' || ch == '\n') {
        if (ch == '\r' && offset < source.length() && source.charAt(offset) == '\n') {
          offset++;
        }
        line++;
        col = 1;
      } else {
        col++;
      }
    }
    assertEquals(targetLine, line, "Target line out of range");
    assertEquals(targetCol, col, "Target column out of range");
    return offset;
  }
}
