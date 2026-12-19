package com.thelivan.tlang.lexer;

import com.thelivan.tlang.diag.Span;
import java.util.Objects;

public record Token(TokenKind kind, String value, Span span) {
  public Token {
    Objects.requireNonNull(kind);
    Objects.requireNonNull(value);
    Objects.requireNonNull(span);
  }
}
