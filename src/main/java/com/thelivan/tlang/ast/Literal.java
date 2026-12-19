package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;

public record Literal(Token token) implements Expression {

  @Override
  public Span span() {
    return token.span();
  }
}
