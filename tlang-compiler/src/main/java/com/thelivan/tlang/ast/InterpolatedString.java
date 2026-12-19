package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.List;

public record InterpolatedString(List<Part> parts, Span span) implements Expression {
  public sealed interface Part permits Text, Embedded {}

  public record Text(Token token) implements Part {}

  public record Embedded(Expression expression, Span span) implements Part {}

  public InterpolatedString {
    parts = List.copyOf(parts);
  }
}
