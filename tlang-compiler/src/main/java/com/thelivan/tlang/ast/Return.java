package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.Objects;
import java.util.Optional;

/** {@code return [value]}. */
public record Return(Optional<Expression> value, Span span) implements Expression {
  public Return {
    Objects.requireNonNull(value);
    Objects.requireNonNull(span);
  }
}
