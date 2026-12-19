package com.thelivan.tlang.lexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.thelivan.tlang.diag.DiagnosticBag;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class VocabularyTest {
  private final DiagnosticBag diagnostics = new DiagnosticBag();

  private Lexer lexer(String source) {
    return new Lexer("test.tl", source, diagnostics);
  }

  private List<Token> tokens(String source) {
    var lexer = lexer(source);
    var result = new ArrayList<Token>();
    while (true) {
      var token = lexer.next();
      result.add(token);
      if (token.kind() == TokenKind.EOF) {
        return result;
      }
    }
  }

  @Test
  void classifiesKeywordsAndBooleanLiterals() {
    var source =
        "module import pub record enum fn io let var with if else match for in "
            + "while return requires ensures test assert true false";
    var expected =
        List.of(
            TokenKind.MODULE,
            TokenKind.IMPORT,
            TokenKind.PUB,
            TokenKind.RECORD,
            TokenKind.ENUM,
            TokenKind.FN,
            TokenKind.IO,
            TokenKind.LET,
            TokenKind.VAR,
            TokenKind.WITH,
            TokenKind.IF,
            TokenKind.ELSE,
            TokenKind.MATCH,
            TokenKind.FOR,
            TokenKind.IN,
            TokenKind.WHILE,
            TokenKind.RETURN,
            TokenKind.REQUIRES,
            TokenKind.ENSURES,
            TokenKind.TEST,
            TokenKind.ASSERT,
            TokenKind.BOOL,
            TokenKind.BOOL,
            TokenKind.EOF);
    assertEquals(expected, tokens(source).stream().map(Token::kind).toList());
  }

  @Test
  void keywordsOnlyMatchEntireWords() {
    var names =
        List.of(
            "moduleX",
            "imported",
            "public",
            "recorder",
            "enumValue",
            "fnx",
            "iota",
            "letter",
            "variable",
            "within",
            "iffy",
            "elsewhere",
            "matcher",
            "format",
            "inside",
            "whiling",
            "returned",
            "require",
            "ensure",
            "testing",
            "assertion",
            "truth",
            "falsy");
    var result = tokens(String.join(" ", names));
    assertEquals(names, result.subList(0, names.size()).stream().map(Token::value).toList());
    assertEquals(
        List.of(TokenKind.IDENT),
        result.stream()
            .filter(token -> token.kind() != TokenKind.EOF)
            .map(Token::kind)
            .distinct()
            .toList());
    assertEquals(TokenKind.EOF, result.getLast().kind());
  }

  @Test
  void classifiesBuiltinsAndTypeIdentifiers() {
    for (var text : List.of("result", "todo", "panic", "_", "value_1")) {
      assertEquals(TokenKind.IDENT, TokenKind.word(text), text);
    }
    for (var text : List.of("Some", "None", "Ok", "Err", "Account", "T1")) {
      assertEquals(TokenKind.TYPE_IDENT, TokenKind.word(text), text);
    }
    var result = tokens("result todo panic Some None Ok Err Account");
    assertEquals(
        List.of(
            TokenKind.IDENT,
            TokenKind.IDENT,
            TokenKind.IDENT,
            TokenKind.TYPE_IDENT,
            TokenKind.TYPE_IDENT,
            TokenKind.TYPE_IDENT,
            TokenKind.TYPE_IDENT,
            TokenKind.TYPE_IDENT,
            TokenKind.EOF),
        result.stream().map(Token::kind).toList());
  }

  @Test
  void lexesAllPunctuatorsAndOperators() {
    record Case(String text, TokenKind kind) {}
    var cases =
        List.of(
            new Case("+", TokenKind.PLUS), new Case("-", TokenKind.MINUS),
            new Case("*", TokenKind.STAR), new Case("/", TokenKind.SLASH),
            new Case("%", TokenKind.PERCENT), new Case("!", TokenKind.BANG),
            new Case("<", TokenKind.LESS), new Case("<=", TokenKind.LESS_EQUAL),
            new Case(">", TokenKind.GREATER), new Case(">=", TokenKind.GREATER_EQUAL),
            new Case("==", TokenKind.EQUAL_EQUAL), new Case("!=", TokenKind.BANG_EQUAL),
            new Case("&&", TokenKind.AND_AND), new Case("||", TokenKind.OR_OR),
            new Case("|>", TokenKind.PIPE), new Case("(", TokenKind.LEFT_PAREN),
            new Case(")", TokenKind.RIGHT_PAREN), new Case("[", TokenKind.LEFT_BRACKET),
            new Case("]", TokenKind.RIGHT_BRACKET), new Case("{", TokenKind.LEFT_BRACE),
            new Case("}", TokenKind.RIGHT_BRACE), new Case("#{", TokenKind.MAP_OPEN),
            new Case(".", TokenKind.DOT), new Case(":", TokenKind.COLON),
            new Case(",", TokenKind.COMMA), new Case("=", TokenKind.EQUAL),
            new Case("->", TokenKind.ARROW), new Case("?", TokenKind.QUESTION));
    for (var testCase : cases) {
      var result = tokens(testCase.text());
      assertEquals(2, result.size(), testCase.text());
      assertEquals(testCase.kind(), result.getFirst().kind(), testCase.text());
      assertEquals(testCase.text(), result.getFirst().value(), testCase.text());
      assertEquals(TokenKind.EOF, result.getLast().kind(), testCase.text());
    }
    assertFalse(diagnostics.hasErrors(), diagnostics.diagnostics().toString());
  }

  @Test
  void longestMatchWinsWithoutMergingSeparateTokens() {
    var result = tokens("<=<>=!====>|>->#{==!=&&||");
    assertEquals(
        List.of(
            TokenKind.LESS_EQUAL,
            TokenKind.LESS,
            TokenKind.GREATER_EQUAL,
            TokenKind.BANG_EQUAL,
            TokenKind.EQUAL_EQUAL,
            TokenKind.EQUAL,
            TokenKind.GREATER,
            TokenKind.PIPE,
            TokenKind.ARROW,
            TokenKind.MAP_OPEN,
            TokenKind.EQUAL_EQUAL,
            TokenKind.BANG_EQUAL,
            TokenKind.AND_AND,
            TokenKind.OR_OR,
            TokenKind.EOF),
        result.stream().map(Token::kind).toList());
    assertEquals(
        List.of(
            "<=", "<", ">=", "!=", "==", "=", ">", "|>", "->", "#{", "==", "!=", "&&", "||", ""),
        result.stream().map(Token::value).toList());
  }

  @Test
  void emptyInputYieldsStableEof() {
    var result = tokens("");
    assertEquals(1, result.size());
    var eof = result.getFirst();
    assertEquals(TokenKind.EOF, eof.kind());
    assertEquals("", eof.value());
    assertEquals(eof, lexer("").next());
    assertFalse(diagnostics.hasErrors());
  }
}
