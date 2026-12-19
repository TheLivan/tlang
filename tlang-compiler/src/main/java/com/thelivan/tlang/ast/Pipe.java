package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.ArrayList;
import java.util.List;

public record Pipe(Expression input, Call step, Span span) implements Expression {
  public List<Expression> arguments() {
    var arguments = new ArrayList<Expression>(step.arguments().size() + 1);
    arguments.add(input);
    arguments.addAll(step.arguments());
    return List.copyOf(arguments);
  }
}
