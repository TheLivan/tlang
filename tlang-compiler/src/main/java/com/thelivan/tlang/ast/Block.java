package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.List;
import java.util.Objects;

/** A braced sequence of statements; the last item is the value of the block. */
public record Block(List<Expression> items, Span span) implements Expression {
  public Block {
    items = List.copyOf(items);
    Objects.requireNonNull(span);
  }
}
