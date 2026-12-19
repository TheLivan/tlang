package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.List;

public record Update(Expression target, List<FieldInit> fields, Span span) implements Expression {
  public Update {
    fields = List.copyOf(fields);
  }
}
