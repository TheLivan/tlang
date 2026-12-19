package com.thelivan.tlang.lexer;

import java.util.Objects;
import java.util.function.Supplier;

/** Filters raw lexer newlines according to SPEC §2.3 using one-token lookahead. */
final class Newlines {
  private final Supplier<Token> raw;
  private int parentheses;
  private int brackets;
  private Token lookahead;
  private boolean suppressAfter = true;
  private boolean afterOperand;

  Newlines(Supplier<Token> raw) {
    this.raw = Objects.requireNonNull(raw);
  }

  Token next() {
    if (lookahead != null) {
      Token token = lookahead;
      lookahead = null;
      return emit(token);
    }
    Token token = raw.get();
    if (token.kind() != TokenKind.NL) {
      return emit(token);
    }
    Token firstNewline = token;
    Token following = raw.get();
    while (following.kind() == TokenKind.NL) {
      following = raw.get();
    }
    if (shouldSuppress(following.kind())) {
      return emit(following);
    }
    lookahead = following;
    suppressAfter = true;
    afterOperand = false;
    return firstNewline;
  }

  private Token emit(Token token) {
    TokenKind kind = token.kind();
    updateDelimiters(kind);
    boolean binaryMinus = kind == TokenKind.MINUS && afterOperand;
    suppressAfter = binaryMinus || suppressesAfter(kind);
    afterOperand = endsOperand(kind);
    return token;
  }

  private boolean shouldSuppress(TokenKind following) {
    return suppressAfter || parentheses > 0 || brackets > 0 || suppressesBefore(following);
  }

  private void updateDelimiters(TokenKind kind) {
    switch (kind) {
      case LEFT_PAREN -> parentheses++;
      case RIGHT_PAREN -> parentheses = Math.max(0, parentheses - 1);
      case LEFT_BRACKET -> brackets++;
      case RIGHT_BRACKET -> brackets = Math.max(0, brackets - 1);
      default -> {}
    }
  }

  private static boolean suppressesAfter(TokenKind kind) {
    return switch (kind) {
      case LEFT_BRACE,
          MAP_OPEN,
          INTERPOLATION_START,
          COMMA,
          COLON,
          DOT,
          ARROW,
          EQUAL,
          WITH,
          PLUS,
          STAR,
          SLASH,
          PERCENT,
          EQUAL_EQUAL,
          BANG_EQUAL,
          LESS,
          LESS_EQUAL,
          GREATER,
          GREATER_EQUAL,
          AND_AND,
          OR_OR,
          PIPE,
          EOF ->
          true;
      default -> false;
    };
  }

  private static boolean suppressesBefore(TokenKind kind) {
    return switch (kind) {
      case RIGHT_BRACE, INTERPOLATION_END, PIPE, ELSE -> true;
      default -> false;
    };
  }

  private static boolean endsOperand(TokenKind kind) {
    return switch (kind) {
      case INT,
          FLOAT,
          BOOL,
          STRING,
          STRING_END,
          IDENT,
          TYPE_IDENT,
          RIGHT_PAREN,
          RIGHT_BRACKET,
          RIGHT_BRACE,
          QUESTION ->
          true;
      default -> false;
    };
  }
}
