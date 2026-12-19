package com.thelivan.tlang;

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
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.TextEdit;
import java.util.List;
import org.junit.jupiter.api.Test;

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
    error("import std.math", E102_UNKNOWN_MODULE, new Span(2, 8, 2, 16));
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
  void pureCannotCallImpure() {
    var d = error("io fn log() {}\nfn f() { log() }", E301_IMPURE_CALL, new Span(3, 10, 3, 15));
    assertEquals(new TextEdit(new Span(3, 1, 3, 3), "io fn"), d.suggestedFixes().getFirst().edit());
  }

  @Test
  void detectsEffectsInNestedCallsAndForwardReferences() {
    error(
        "fn f() -> Int { 1 + read() }\nio fn read() -> Int { 1 }",
        E301_IMPURE_CALL,
        new Span(2, 21, 2, 27));
  }
}
