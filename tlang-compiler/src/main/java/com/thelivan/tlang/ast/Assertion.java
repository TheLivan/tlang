package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.Objects;
import java.util.Optional;

/** {@code assert condition[, message]}. */
public record Assertion(Expression condition, Optional<Expression> message, Span span)
    implements Expression {
  public Assertion {
    Objects.requireNonNull(condition);
    Objects.requireNonNull(message);
    Objects.requireNonNull(span);
  }
}
