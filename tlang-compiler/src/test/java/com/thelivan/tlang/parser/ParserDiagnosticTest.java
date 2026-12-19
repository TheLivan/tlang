package com.thelivan.tlang.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.ast.Binary;
import com.thelivan.tlang.ast.ErrorExpression;
import com.thelivan.tlang.ast.Unary;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ParserDiagnosticTest {
  private static void assertSyntaxError(String source, Span span, String expected, String found) {
    var result = Parser.parse("expr.tl", source);
    assertEquals(1, result.diagnostics().size(), () -> result.diagnostics().toString());
    var error = result.diagnostics().getFirst();
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, error.code());
    assertEquals("expr.tl", error.file());
    assertEquals(span, error.span());
    assertEquals(expected, error.expected());
    assertEquals(found, error.found());
    assertTrue(error.suggestedFixes().isEmpty());
  }

  @Test
  void requiresEndOfInput() {
    assertSyntaxError("1 + 2 )", new Span(1, 7, 1, 8), "EOF", ")");
    assertSyntaxError("1 23", new Span(1, 3, 1, 5), "EOF", "23");
  }

  @Test
  void missingOperandHasAnExplicitErrorNode() {
    assertSyntaxError("--", new Span(1, 3, 1, 3), "expression", "EOF");
    var outer = assertInstanceOf(Unary.class, Parser.parse("--").expression());
    var inner = assertInstanceOf(Unary.class, outer.expression());
    assertEquals(new ErrorExpression(new Span(1, 3, 1, 3)), inner.expression());
    var binary = assertInstanceOf(Binary.class, Parser.parse("1 +").expression());
    assertInstanceOf(ErrorExpression.class, binary.right());
  }

  @Test
  void pointsToTheMissingExpressionOrDelimiter() {
    assertSyntaxError("", new Span(1, 1, 1, 1), "expression", "EOF");
    assertSyntaxError("(1 2)", new Span(1, 4, 1, 5), ")", "2");
    assertSyntaxError("()", new Span(1, 2, 1, 3), "expression", ")");
    assertSyntaxError("1 +\r\n  (3", new Span(2, 5, 2, 5), ")", "EOF");
    assertSyntaxError("(1 + )", new Span(1, 6, 1, 7), "expression", ")");
  }

  @Test
  void newlineBeforeMinusEndsTheExpressionOutsideParentheses() {
    assertSyntaxError("1\n-2", new Span(2, 1, 2, 2), "EOF", "-");
    assertTrue(Parser.parse("(1\n-2)").diagnostics().isEmpty());
  }

  @Test
  void comparisonAndEqualityChainsFailOnTheSecondOperator() {
    assertSyntaxError("1 < 2 < 3", new Span(1, 7, 1, 8), "end of comparison", "<");
    assertSyntaxError("1 >= 2 <= 3", new Span(1, 8, 1, 10), "end of comparison", "<=");
    assertSyntaxError("1 == 2 != 3", new Span(1, 8, 1, 10), "end of equality", "!=");
    assertSyntaxError("1 < 2 < 3 < 4", new Span(1, 7, 1, 8), "end of comparison", "<");
    assertSyntaxError(
        "true || 1 < 2 < 3 && false", new Span(1, 15, 1, 16), "end of comparison", "<");

    var errors = Parser.parse("1 < 2 <= 3 == 4 == 5").diagnostics();
    assertEquals(
        List.of(new Span(1, 7, 1, 9), new Span(1, 17, 1, 19)),
        errors.stream().map(Diagnostic::span).toList());
    assertTrue(errors.stream().allMatch(e -> e.code() == ErrorCode.E004_SYNTAX_ERROR));
  }

  @Test
  void chainRecoveryKeepsALeftNestedTree() {
    var root = assertInstanceOf(Binary.class, Parser.parse("1 < 2 < 3").expression());
    assertEquals(new Span(1, 1, 1, 10), root.span());
    assertInstanceOf(Binary.class, root.left());
  }

  @Test
  void parenthesesAndOtherLevelsAreNotChains() {
    assertTrue(Parser.parse("(1 < 2) < 3").diagnostics().isEmpty());
    assertTrue(Parser.parse("1 < 2 == 3 < 4").diagnostics().isEmpty());
    assertTrue(Parser.parse("1 < 2 && 3 < 4 || 5 == 6").diagnostics().isEmpty());
  }

  @Test
  void missingOperandOfNewOperatorsIsReported() {
    assertSyntaxError("true &&", new Span(1, 8, 1, 8), "expression", "EOF");
    assertSyntaxError("!", new Span(1, 2, 1, 2), "expression", "EOF");
    assertSyntaxError("1 == &&", new Span(1, 6, 1, 8), "expression", "&&");
  }

  @Test
  void surroundingLineBreaksAreAllowedButNotBetweenOperands() {
    assertTrue(Parser.parse("\n\n1 + 2\n\n").diagnostics().isEmpty());
    assertSyntaxError("1\n2", new Span(2, 1, 2, 2), "EOF", "2");
    assertSyntaxError("true\n&& false", new Span(2, 1, 2, 3), "EOF", "&&");
    assertSyntaxError("\n", new Span(2, 1, 2, 1), "expression", "EOF");
    assertTrue(Parser.parse("1 &&\n true").diagnostics().isEmpty());
    assertTrue(Parser.parse("(1 <\n 2\n && true)").diagnostics().isEmpty());
  }

  @Test
  void keepsLexicalErrorsAfterTrailingJunkWithoutDuplicatingThem() {
    var errors = Parser.parse("42 ) ; @").diagnostics();
    assertEquals(
        List.of(
            ErrorCode.E004_SYNTAX_ERROR,
            ErrorCode.E003_SEMICOLON_FORBIDDEN,
            ErrorCode.E001_UNEXPECTED_CHAR),
        errors.stream().map(Diagnostic::code).toList());
    assertEquals(1, Parser.parse("1;").diagnostics().size());
    assertEquals(1, Parser.parse("@").diagnostics().size());
  }

  @ParameterizedTest
  @ValueSource(strings = {"1__2", "1_", "1.2.3", "0x12", "(1 + 2", "2 */ 3", "1\u0000"})
  void rejectsMalformedInput(String source) {
    assertFalse(Parser.parse(source).diagnostics().isEmpty());
  }

  @Test
  void handlesDeeplyNestedGroupsAndMissingDelimiters() {
    String start = "(".repeat(10_000) + "0";
    var result = Parser.parse(start + ")".repeat(10_000));
    assertTrue(result.diagnostics().isEmpty());
    assertEquals(new Span(1, 1, 1, 20_002), result.expression().span());
    assertSyntaxError(start, new Span(1, 10_002, 1, 10_002), ")", "EOF");
  }

  @Test
  void handlesLongNotChainsAndOperatorChains() {
    var not = Parser.parse("!".repeat(10_000) + "true");
    assertTrue(not.diagnostics().isEmpty());
    assertEquals(new Span(1, 1, 1, 10_005), not.expression().span());

    var or = Parser.parse("true" + " || true".repeat(10_000));
    assertTrue(or.diagnostics().isEmpty());
    assertEquals(new Span(1, 1, 1, 80_005), or.expression().span());

    var comparisons = Parser.parse("1" + " < 2".repeat(10_000));
    assertEquals(1, comparisons.diagnostics().size());
  }

  @Test
  void handlesLongUnaryChainsWithoutUsingTheCallStack() {
    var result = Parser.parse("-".repeat(10_000) + "7");
    assertTrue(result.diagnostics().isEmpty());
    assertEquals(new Span(1, 1, 1, 10_002), result.expression().span());
  }
}
