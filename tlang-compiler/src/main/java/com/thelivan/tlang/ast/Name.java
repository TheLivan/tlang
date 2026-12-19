package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;

public record Name(Token identifier) implements Expression {
  @Override
  public Span span() {
    return identifier.span();
  }
}
