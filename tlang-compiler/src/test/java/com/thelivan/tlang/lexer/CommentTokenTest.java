package com.thelivan.tlang.lexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.Span;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CommentTokenTest {
  private static List<Token> comments(String source) {
    var bag = new DiagnosticBag();
    var comments = new ArrayList<Token>();
    var lexer = new Lexer("test.tl", source, bag, comments::add);
    var baseline = new DiagnosticBag();
    var normal = new Lexer("test.tl", source, baseline);
    Token token;
    do {
      token = normal.next();
      assertEquals(token, lexer.next());
    } while (token.kind() != TokenKind.EOF);
    assertEquals(baseline.diagnostics(), bag.diagnostics());
    return comments;
  }

  @Test
  void preservesSpellingAndSpansWithoutChangingNewlineHandling() {
    assertEquals(
        List.of(
            new Token(TokenKind.COMMENT, "// head 🌍", new Span(1, 1, 1, 10)),
            new Token(TokenKind.COMMENT, "/* outer /* nested */\n */", new Span(2, 3, 3, 4)),
            new Token(TokenKind.COMMENT, "//", new Span(3, 7, 3, 9))),
        comments("// head 🌍\r\n1 /* outer /* nested */\n */ 8 //\n2"));
  }

  @Test
  void distinguishesStringContentsFromCommentsInsideInterpolations() {
    assertTrue(comments("\"// not /* either */\"").isEmpty());
    assertEquals(
        List.of("/* } */", "// end", "/*\n*/", "/* out */"),
        comments("\"a//b${x /* } */ + \"/*s*/\" // end\n}c${y /*\n*/ z}\" /* out */").stream()
            .map(Token::value)
            .toList());
  }

  @Test
  void doesNotEmitAnUnterminatedBlockComment() {
    assertEquals(
        List.of(new Token(TokenKind.COMMENT, "// ok", new Span(1, 1, 1, 6))),
        comments("// ok\n/* outer /* inner */"));
  }
}
