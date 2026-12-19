package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.Objects;

/**
 * {@code if} expression. {@code else if} nests a {@code Conditional} as the only item of the else
 * block; an omitted {@code else} is an empty, zero-width block.
 */
public record Conditional(Expression condition, Block thenBranch, Block elseBranch, Span span)
    implements Expression {
  public Conditional {
    Objects.requireNonNull(condition);
    Objects.requireNonNull(thenBranch);
    Objects.requireNonNull(elseBranch);
    Objects.requireNonNull(span);
  }
}
