package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.Objects;

/** {@code while condition body}. */
public record WhileLoop(Expression condition, Block body, Span span) implements Expression {
  public WhileLoop {
    Objects.requireNonNull(condition);
    Objects.requireNonNull(body);
    Objects.requireNonNull(span);
  }
}
