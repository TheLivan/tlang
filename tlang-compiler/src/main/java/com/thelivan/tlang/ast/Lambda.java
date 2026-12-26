package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Lambda expression: {@code [io] fn(x, y: Int) [-> Str] { ... }}. */
public record Lambda(
    boolean io,
    Token keyword,
    List<Param> parameters,
    Optional<TypeRef> result,
    Block body,
    Span span)
    implements Expression {

  public record Param(Token name, Optional<TypeRef> type) {
    public Param {
      Objects.requireNonNull(name);
      Objects.requireNonNull(type);
    }
  }

  public Lambda {
    Objects.requireNonNull(keyword);
    parameters = List.copyOf(parameters);
    Objects.requireNonNull(result);
    Objects.requireNonNull(body);
    Objects.requireNonNull(span);
  }
}
