package com.thelivan.tlang.lexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StringTokenTest {
  private final DiagnosticBag diagnostics = new DiagnosticBag();

  private List<Token> tokens(String source) {
    var lexer = new Lexer("text.tl", source, diagnostics);
    var result = new ArrayList<Token>();
    for (Token token = lexer.next(); token.kind() != TokenKind.EOF; token = lexer.next()) {
      result.add(token);
    }
    return result;
  }

  @Test
  void preservesEscapesWithoutOpeningInterpolation() {
    String source = "\"\\\\\\\"\\${x}\\n\\r\\t; // /* */\"";
    var result = tokens(source);
    assertEquals(
        List.of(new Token(TokenKind.STRING, source, new Span(1, 1, 1, source.length() + 1))),
        result);
    assertTrue(diagnostics.diagnostics().isEmpty());
  }

  @Test
  void interpolationPartsHavePreciseSpansAndNoEmptyText() {
    assertEquals(
        List.of(
            new Token(TokenKind.STRING_START, "\"", new Span(1, 1, 1, 2)),
            new Token(TokenKind.STRING_TEXT, "x=", new Span(1, 2, 1, 4)),
            new Token(TokenKind.INTERPOLATION_START, "${", new Span(1, 4, 1, 6)),
            new Token(TokenKind.IDENT, "x", new Span(1, 6, 1, 7)),
            new Token(TokenKind.INTERPOLATION_END, "}", new Span(1, 7, 1, 8)),
            new Token(TokenKind.STRING_END, "\"", new Span(1, 8, 1, 9))),
        tokens("\"x=${x}\""));
    assertTrue(diagnostics.diagnostics().isEmpty());
  }

  @Test
  void onlyTheMatchingBraceResumesStringText() {
    String source = "\"a${f(#{\"}\": \"${x}\"}, Box { a: 2 }) /* } */}${y}b\"";
    var result = tokens(source);
    assertEquals(
        List.of("a", "b"),
        result.stream().filter(t -> t.kind() == TokenKind.STRING_TEXT).map(Token::value).toList());
    assertEquals(3, result.stream().filter(t -> t.kind() == TokenKind.INTERPOLATION_END).count());
    assertEquals(2, result.stream().filter(t -> t.kind() == TokenKind.RIGHT_BRACE).count());
    assertEquals(TokenKind.STRING_END, result.getLast().kind());
    assertTrue(diagnostics.diagnostics().isEmpty());
  }

  @Test
  void invalidEscapeHighlightsOnlyTheEscapeAndPreservesTheFollowingToken() {
    var result = tokens("\"a\\q\" + 2");
    assertEquals(TokenKind.INT, result.getLast().kind());
    assertEquals(1, diagnostics.diagnostics().size());
    var error = diagnostics.diagnostics().getFirst();
    assertEquals(ErrorCode.E001_UNEXPECTED_CHAR, error.code());
    assertEquals(new Span(1, 3, 1, 5), error.span());
    assertTrue(error.suggestedFixes().isEmpty());
  }

  @Test
  void unclosedStringRecoversAtTheNextLine() {
    var result = tokens("\"abc\r\n42");
    assertEquals(TokenKind.ERROR, result.getFirst().kind());
    assertEquals(TokenKind.INT, result.getLast().kind());
    var error = diagnostics.diagnostics().getFirst();
    assertEquals(ErrorCode.E002_UNTERMINATED_LITERAL, error.code());
    assertEquals(new Span(1, 1, 1, 5), error.span());
    assertEquals("\"", error.expected());
    assertEquals("NL", error.found());
    assertTrue(error.suggestedFixes().isEmpty());
  }

  @Test
  void missingInterpolationBraceProducesOneErrorAtEof() {
    var result = tokens("\"a${1");
    assertEquals(TokenKind.ERROR, result.getLast().kind());
    assertEquals(1, diagnostics.diagnostics().size());
    var error = diagnostics.diagnostics().getFirst();
    assertEquals(ErrorCode.E002_UNTERMINATED_LITERAL, error.code());
    assertEquals(new Span(1, 3, 1, 6), error.span());
    assertEquals("}", error.expected());
    assertEquals("EOF", error.found());
    assertTrue(error.suggestedFixes().isEmpty());
  }
}
