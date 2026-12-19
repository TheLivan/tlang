package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.List;

public record RecordLiteral(Expression type, List<FieldInit> fields, Span span)
    implements Expression {
  public RecordLiteral {
    fields = List.copyOf(fields);
  }
}
