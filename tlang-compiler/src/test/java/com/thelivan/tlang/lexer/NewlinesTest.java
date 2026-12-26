package com.thelivan.tlang.lexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.Span;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NewlinesTest {
  private List<Token> newlines(String source) {
    var bag = new DiagnosticBag();
    var lexer = new Lexer("test.tl", source, bag);
    var result = new ArrayList<Token>();
    for (var token = lexer.next(); token.kind() != TokenKind.EOF; token = lexer.next()) {
      if (token.kind() == TokenKind.NL) {
        result.add(token);
      }
    }
    assertTrue(bag.diagnostics().isEmpty(), () -> bag.diagnostics().toString());
    return result;
  }

  @Test
  void collapsesRunsToTheirFirstPhysicalBreakWithoutAddingOneAtEof() {
    assertEquals(
        List.of(new Token(TokenKind.NL, "\r\n", new Span(2, 2, 3, 1))),
        newlines("\na\r\n\n// comment\nb"));
    assertTrue(newlines("\n\n // blank\n").isEmpty());
    assertEquals(1, newlines("1\n\n").size());
    assertTrue(newlines("1 +\n").isEmpty());
    assertEquals(
        List.of(new Token(TokenKind.NL, "\n", new Span(1, 5, 2, 1))), newlines("a /*\n\n*/ b"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "+", "-", "*", "/", "%", "==", "!=", "<", "<=", ">", ">=", "&&", "||", "|>", ",", ":", ".",
        "->", "=", "with", "{", "#{"
      })
  void allowsContinuationAfterOperatorsAndOpeningTokens(String operator) {
    assertTrue(newlines("a " + operator + " // comment\n\n b").isEmpty());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "(\na\nb\n)",
        "f([a\nb]\n)",
        "[1\n2]",
        "a\n\n|> f()",
        "a /*\n*/ |> f()",
        "{ a\n}",
        "}\nelse {",
        "a? -\n b",
        "\"a ${x} z\" -\n b",
        "\"${\n x +\n y\n}\"",
        "a -\n -b",
        "(a) -\n b"
      })
  void suppressesBreaksWithinDelimitersAndBeforeContinuations(String source) {
    assertTrue(newlines(source).isEmpty());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "return\n x",
        "return\n -1",
        "f\n(x)",
        "a\n-b",
        "a\n +b",
        "let x = -\n1",
        "a + -\nb",
        "!\nflag",
        "{a\nb}",
        "f({ x\ny })",
        "a\n// line\nb",
        "\"${a\nb}\"",
        "a -\n -\n b",
        "a /* a /* b */\n */ b"
      })
  void preservesStatementBoundariesAndBreaksAfterUnaryOperators(String source) {
    assertEquals(1, newlines(source).size());
  }
}
