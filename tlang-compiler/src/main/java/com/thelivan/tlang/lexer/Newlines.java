package com.thelivan.tlang.lexer;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.Supplier;

/** Filters raw lexer newlines according to SPEC §2.3 using one-token lookahead. */
final class Newlines {
  private final Supplier<Token> raw;
  private final ArrayDeque<TokenKind> delimiters = new ArrayDeque<>();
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
    suppressAfter = kind.continuesLine(afterOperand) || suppressesAfter(kind);
    afterOperand = kind.endsOperand();
    return token;
  }

  private boolean shouldSuppress(TokenKind following) {
    TokenKind enclosing = delimiters.peek();
    return suppressAfter
        || enclosing == TokenKind.LEFT_PAREN
        || enclosing == TokenKind.LEFT_BRACKET
        || suppressesBefore(following);
  }

  private void updateDelimiters(TokenKind kind) {
    switch (kind) {
      case LEFT_PAREN, LEFT_BRACKET, LEFT_BRACE, MAP_OPEN, INTERPOLATION_START ->
          delimiters.push(kind);
      case RIGHT_PAREN -> pop(TokenKind.LEFT_PAREN);
      case RIGHT_BRACKET -> pop(TokenKind.LEFT_BRACKET);
      case RIGHT_BRACE -> {
        if (delimiters.peek() == TokenKind.LEFT_BRACE || delimiters.peek() == TokenKind.MAP_OPEN) {
          delimiters.pop();
        }
      }
      case INTERPOLATION_END -> pop(TokenKind.INTERPOLATION_START);
      default -> {}
    }
  }

  private void pop(TokenKind expected) {
    if (delimiters.peek() == expected) {
      delimiters.pop();
    }
  }

  private static boolean suppressesAfter(TokenKind kind) {
    return switch (kind) {
      case LEFT_BRACE, MAP_OPEN, INTERPOLATION_START, COMMA, EOF -> true;
      default -> false;
    };
  }

  private static boolean suppressesBefore(TokenKind kind) {
    return switch (kind) {
      case RIGHT_BRACE, INTERPOLATION_END, PIPE, ELSE -> true;
      default -> false;
    };
  }
}
