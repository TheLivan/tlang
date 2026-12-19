package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.Objects;

/** {@code name = value}. */
public record Assign(Token name, Expression value, Span span) implements Expression {
  public Assign {
    Objects.requireNonNull(name);
    Objects.requireNonNull(value);
    Objects.requireNonNull(span);
  }
}
