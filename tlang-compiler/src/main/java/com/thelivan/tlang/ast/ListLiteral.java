package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.List;

public record ListLiteral(List<Expression> elements, Span span) implements Expression {
  public ListLiteral {
    elements = List.copyOf(elements);
  }
}
