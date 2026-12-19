package com.thelivan.tlang.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.thelivan.tlang.ast.Binary;
import com.thelivan.tlang.ast.BinaryOp;
import com.thelivan.tlang.ast.ErrorExpression;
import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.Literal;
import com.thelivan.tlang.ast.Paren;
import com.thelivan.tlang.ast.Unary;
import com.thelivan.tlang.ast.UnaryOp;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ParserTest {

  /**
   * Renders the AST as an S-expression: {@code (+ 1 (* 2 3))}, {@code (neg 5)}, {@code (paren 1)}.
   */
  private static String sexpr(Expression expression) {
    return switch (expression) {
      case Literal literal -> literal.token().value();
      case Unary unary -> "(" + symbol(unary.operation()) + " " + sexpr(unary.expression()) + ")";
      case Binary binary ->
          "("
              + symbol(binary.operation())
              + " "
              + sexpr(binary.left())
              + " "
              + sexpr(binary.right())
              + ")";
      case Paren paren -> "(paren " + sexpr(paren.expression()) + ")";
      case ErrorExpression ignored -> "<error>";
      default -> throw new AssertionError("Unexpected expression: " + expression);
    };
  }

  private static String symbol(UnaryOp operation) {
    return switch (operation) {
      case NEGATE -> "neg";
      case NOT -> "not";
    };
  }

  private static String symbol(BinaryOp operation) {
    return switch (operation) {
      case ADD -> "+";
      case SUBTRACT -> "-";
      case MULTIPLY -> "*";
      case DIVIDE -> "/";
      case REMAINDER -> "%";
      case LESS -> "<";
      case LESS_EQUAL -> "<=";
      case GREATER -> ">";
      case GREATER_EQUAL -> ">=";
      case EQUAL -> "==";
      case NOT_EQUAL -> "!=";
      case AND -> "&&";
      case OR -> "||";
    };
  }

  private static Expression parseValid(String source) {
    var result = Parser.parse(source);
    assertEquals(List.of(), result.diagnostics(), "unexpected diagnostics for: " + source);
    return result.expression();
  }

  @ParameterizedTest(name = "{0}  =>  {1}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          42                                    | 42
          (42)                                  | (paren 42)
          (((1)))                               | (paren (paren (paren 1)))
          (7 + 6) * (42 + 56)                   | (* (paren (+ 7 6)) (paren (+ 42 56)))
          ((2 + 3) * (4 - 1)) / (5 + 5)         | (/ (paren (* (paren (+ 2 3)) (paren (- 4 1)))) (paren (+ 5 5)))
          """)
  void literalsAndParens(String source, String expected) {
    assertEquals(expected, sexpr(parseValid(source)));
  }

  @ParameterizedTest(name = "{0}  =>  {1}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          1 + 2 + 3 + 4                         | (+ (+ (+ 1 2) 3) 4)
          10 - 3 - 2                            | (- (- 10 3) 2)
          2 * 3 * 4                             | (* (* 2 3) 4)
          7 / 6 / 42 / 56                       | (/ (/ (/ 7 6) 42) 56)
          7 % 6 % 4                             | (% (% 7 6) 4)
          8 * 4 / 2                             | (/ (* 8 4) 2)
          8 / 4 * 2 % 3                         | (% (* (/ 8 4) 2) 3)
          1 - 2 - 3 - 4 - 5 - 6 - 7 - 8 - 9 - 10 | (- (- (- (- (- (- (- (- (- 1 2) 3) 4) 5) 6) 7) 8) 9) 10)
          """)
  void leftAssociativity(String source, String expected) {
    assertEquals(expected, sexpr(parseValid(source)));
  }

  @ParameterizedTest(name = "{0}  =>  {1}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          2 + 3 * 4 - 6 / 2                     | (- (+ 2 (* 3 4)) (/ 6 2))
          2 + 3 * 4 - 6 / 2 + 7                 | (+ (- (+ 2 (* 3 4)) (/ 6 2)) 7)
          1 + 2 - 3 * 4 / 2 + 5 - 6             | (- (+ (- (+ 1 2) (/ (* 3 4) 2)) 5) 6)
          1 + 2 % 3                             | (+ 1 (% 2 3))
          1 % 2 + 3                             | (+ (% 1 2) 3)
          (1 + 2) % 3                           | (% (paren (+ 1 2)) 3)
          10 % 3 * 2 - 1 / 5 % 2                | (- (* (% 10 3) 2) (% (/ 1 5) 2))
          """)
  void precedence(String source, String expected) {
    assertEquals(expected, sexpr(parseValid(source)));
  }

  @ParameterizedTest(name = "{0}  =>  {1}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          -42                                   | (neg 42)
          --7                                   | (neg (neg 7))
          - - - 5                               | (neg (neg (neg 5)))
          5 + -3                                | (+ 5 (neg 3))
          3+-2                                  | (+ 3 (neg 2))
          0 + -0                                | (+ 0 (neg 0))
          -(7 + 2)                              | (neg (paren (+ 7 2)))
          -(2+3)                                | (neg (paren (+ 2 3)))
          --(5+2)                               | (neg (neg (paren (+ 5 2))))
          (--5)                                 | (paren (neg (neg 5)))
          - ( 2 + 3 ) * 4                       | (* (neg (paren (+ 2 3))) 4)
          -(1+2)*3                              | (* (neg (paren (+ 1 2))) 3)
          -2 * 3 + -4                           | (+ (* (neg 2) 3) (neg 4))
          10 / -2 + -3 * -4                     | (+ (/ 10 (neg 2)) (* (neg 3) (neg 4)))
          -2 % 3                                | (% (neg 2) 3)
          """)
  void unaryMinus(String source, String expected) {
    assertEquals(expected, sexpr(parseValid(source)));
  }

  @ParameterizedTest(name = "{0}  =>  {1}")
  @CsvSource(
      delimiter = '~',
      quoteCharacter = '\'',
      textBlock =
          """
          true                                  ~ true
          "hi"                                  ~ "hi"
          !true                                 ~ (not true)
          !!false                               ~ (not (not false))
          !-1 == -!2                            ~ (== (not (neg 1)) (neg (not 2)))
          1 + 2 < 3 * 4                         ~ (< (+ 1 2) (* 3 4))
          1 <= 2 == 3 >= 4                      ~ (== (<= 1 2) (>= 3 4))
          1 < 2 != 3 > 4                        ~ (!= (< 1 2) (> 3 4))
          1 == 2 && 3 != 4                      ~ (&& (== 1 2) (!= 3 4))
          true || false && true                 ~ (|| true (&& false true))
          true && false || true && false        ~ (|| (&& true false) (&& true false))
          true || false || true                 ~ (|| (|| true false) true)
          true && false && true                 ~ (&& (&& true false) true)
          (true || false) && true               ~ (&& (paren (|| true false)) true)
          (1 < 2) < 3                           ~ (< (paren (< 1 2)) 3)
          1 < 2 == true                         ~ (== (< 1 2) true)
          !true && !false                       ~ (&& (not true) (not false))
          -1 < 2 && "a" == "b"                  ~ (&& (< (neg 1) 2) (== "a" "b"))
          """)
  void logicalComparisonAndEqualityOperators(String source, String expected) {
    assertEquals(expected, sexpr(parseValid(source)));
  }

  @Test
  void spansOfBooleanStringAndNotNodes() {
    var root = assertInstanceOf(Binary.class, parseValid("!true && \"s\" == \"t\""));
    assertEquals(BinaryOp.AND, root.operation());
    assertEquals(new Span(1, 1, 1, 20), root.span());
    var not = assertInstanceOf(Unary.class, root.left());
    assertEquals(new Span(1, 1, 1, 6), not.span());
    assertEquals(new Span(1, 2, 1, 6), not.expression().span());
    var equality = assertInstanceOf(Binary.class, root.right());
    assertEquals(new Span(1, 10, 1, 20), equality.span());
    assertEquals("\"s\"", assertInstanceOf(Literal.class, equality.left()).token().value());
  }

  @Test
  void literalKeepsTokenValue() {
    var literal = assertInstanceOf(Literal.class, parseValid("42"));
    assertEquals("42", literal.token().value());
  }

  @Test
  void spansOfNestedBinaryNodes() {
    var root = assertInstanceOf(Binary.class, parseValid("1 + 2 * 3"));
    assertEquals(new Span(1, 1, 1, 10), root.span());
    assertEquals(new Span(1, 1, 1, 2), root.left().span());

    var product = assertInstanceOf(Binary.class, root.right());
    assertEquals(new Span(1, 5, 1, 10), product.span());
    assertEquals(new Span(1, 5, 1, 6), product.left().span());
    assertEquals(new Span(1, 9, 1, 10), product.right().span());
  }

  @Test
  void spansOfLeftAssociativeChain() {
    var root = assertInstanceOf(Binary.class, parseValid("10 - 3 - 2"));
    assertEquals(new Span(1, 1, 1, 11), root.span());

    var inner = assertInstanceOf(Binary.class, root.left());
    assertEquals(new Span(1, 1, 1, 7), inner.span());
    assertEquals(new Span(1, 1, 1, 3), inner.left().span());
    assertEquals(new Span(1, 6, 1, 7), inner.right().span());
    assertEquals(new Span(1, 10, 1, 11), root.right().span());
  }

  @Test
  void spansOfUnaryAndParen() {
    var unary = assertInstanceOf(Unary.class, parseValid("-(1 % 2)"));
    assertEquals(new Span(1, 1, 1, 9), unary.span());

    var paren = assertInstanceOf(Paren.class, unary.expression());
    assertEquals(new Span(1, 2, 1, 9), paren.span());

    var remainder = assertInstanceOf(Binary.class, paren.expression());
    assertEquals(BinaryOp.REMAINDER, remainder.operation());
    assertEquals(new Span(1, 3, 1, 8), remainder.span());
    assertEquals(new Span(1, 3, 1, 4), remainder.left().span());
    assertEquals(new Span(1, 7, 1, 8), remainder.right().span());
  }

  @Test
  void spansOfNestedUnary() {
    var outer = assertInstanceOf(Unary.class, parseValid("- -7"));
    assertEquals(new Span(1, 1, 1, 5), outer.span());
    assertEquals(new Span(1, 3, 1, 5), outer.expression().span());
  }

  @Test
  void spansOfNestedParens() {
    var outer = assertInstanceOf(Paren.class, parseValid("((1))"));
    assertEquals(new Span(1, 1, 1, 6), outer.span());
    assertEquals(new Span(1, 2, 1, 5), outer.expression().span());
    assertEquals(
        new Span(1, 3, 1, 4),
        assertInstanceOf(Paren.class, outer.expression()).expression().span());
  }

  @Test
  void spansAcrossLineBreakAfterBinaryOperator() {
    // SPEC §2: a newline right after a binary operator is ignored.
    var root = assertInstanceOf(Binary.class, parseValid("1 +\n2 * 3"));
    assertEquals(new Span(1, 1, 2, 6), root.span());
    assertEquals(new Span(2, 1, 2, 6), root.right().span());
  }

  @ParameterizedTest
  @CsvSource({"+5,1", "+100,1", "5 + +3,5", "-+5,2", "(+1),2", "-5 + +3,6", "(-+5),3"})
  void unaryPlusDiagnosticPointsAtPlusToken(String source, int column) {
    List<Diagnostic> errors = Parser.parse(source).diagnostics();
    assertEquals(1, errors.size(), () -> errors.toString());
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, errors.getFirst().code());
    assertEquals(new Span(1, column, 1, column + 1), errors.getFirst().span());
  }
}
