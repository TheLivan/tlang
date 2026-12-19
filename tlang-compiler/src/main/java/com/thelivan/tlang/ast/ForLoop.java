package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.Objects;

/** {@code for variable in iterable body}. */
public record ForLoop(Token variable, Expression iterable, Block body, Span span)
    implements Expression {
  public ForLoop {
    Objects.requireNonNull(variable);
    Objects.requireNonNull(iterable);
    Objects.requireNonNull(body);
    Objects.requireNonNull(span);
  }
}
