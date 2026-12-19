package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.List;

public record Call(Expression callee, List<Expression> arguments, Span span) implements Expression {
  public Call {
    arguments = List.copyOf(arguments);
  }
}
