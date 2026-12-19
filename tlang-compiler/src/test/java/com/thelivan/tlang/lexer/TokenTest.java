package com.thelivan.tlang.lexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.TextEdit;
import java.util.List;
import org.junit.jupiter.api.Test;

class TokenTest {
  private final DiagnosticBag diagnostics = new DiagnosticBag();

  private Lexer lexer(String source) {
    return new Lexer("test.tl", source, diagnostics);
  }

  @Test
  void preservesSpellingAndExclusiveEndColumns() {
    var lexer = lexer("42 + 1_000.25");
    assertEquals(new Token(TokenKind.INT, "42", new Span(1, 1, 1, 3)), lexer.next());
    assertEquals(new Token(TokenKind.PLUS, "+", new Span(1, 4, 1, 5)), lexer.next());
    assertEquals(new Token(TokenKind.FLOAT, "1_000.25", new Span(1, 6, 1, 14)), lexer.next());
    var eof = new Token(TokenKind.EOF, "", new Span(1, 14, 1, 14));
    assertEquals(eof, lexer.next());
    assertEquals(eof, lexer.next());
    assertFalse(diagnostics.hasErrors());
  }

  @Test
  void skipsNestedCommentsAndCountsCrLfOnce() {
    var lexer = lexer("// head\r\n/* outer /* nested */\n */ 8 / 2");
    assertEquals(new Token(TokenKind.INT, "8", new Span(3, 5, 3, 6)), lexer.next());
    assertEquals(TokenKind.SLASH, lexer.next().kind());
    assertEquals(TokenKind.INT, lexer.next().kind());
    assertEquals(TokenKind.EOF, lexer.next().kind());
    assertFalse(diagnostics.hasErrors());
  }

  @Test
  void unexpectedCodePointAdvancesOnceAndKeepsTheNextToken() {
    var lexer = lexer("\r\n \uD83C\uDF0D1");
    assertEquals(TokenKind.ERROR, lexer.next().kind());
    assertEquals(new Token(TokenKind.INT, "1", new Span(2, 3, 2, 4)), lexer.next());
    var error = diagnostics.diagnostics().getFirst();
    assertEquals(ErrorCode.E001_UNEXPECTED_CHAR, error.code());
    assertEquals(Severity.ERROR, error.severity());
    assertEquals("test.tl", error.file());
    assertEquals(new Span(2, 2, 2, 3), error.span());
    assertTrue(error.suggestedFixes().isEmpty());
  }

  @Test
  void unterminatedCommentSpansFromOpeningDelimiterToEof() {
    var lexer = lexer(" /*\n/*x*/");
    assertEquals(TokenKind.ERROR, lexer.next().kind());
    assertEquals(TokenKind.EOF, lexer.next().kind());
    assertEquals(1, diagnostics.diagnostics().size());
    var error = diagnostics.diagnostics().getFirst();
    assertEquals(ErrorCode.E002_UNTERMINATED_LITERAL, error.code());
    assertEquals(new Span(1, 2, 2, 6), error.span());
    assertEquals("*/", error.expected());
    assertEquals("EOF", error.found());
    assertTrue(error.suggestedFixes().isEmpty());
  }

  @Test
  void semicolonFixDeletesOnlyTheOffendingToken() {
    var lexer = lexer("1; + 2");
    assertEquals(TokenKind.INT, lexer.next().kind());
    assertEquals(TokenKind.ERROR, lexer.next().kind());
    assertEquals(TokenKind.PLUS, lexer.next().kind());
    var error = diagnostics.diagnostics().getFirst();
    assertEquals(ErrorCode.E003_SEMICOLON_FORBIDDEN, error.code());
    var span = new Span(1, 2, 1, 3);
    assertEquals(span, error.span());
    assertEquals(
        List.of(new TextEdit(span, "")),
        error.suggestedFixes().stream().map(fix -> fix.edit()).toList());
  }
}
