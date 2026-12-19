package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.List;

public record MapLiteral(List<Entry> entries, Span span) implements Expression {
  public record Entry(Expression key, Expression value) {}

  public MapLiteral {
    entries = List.copyOf(entries);
  }
}
