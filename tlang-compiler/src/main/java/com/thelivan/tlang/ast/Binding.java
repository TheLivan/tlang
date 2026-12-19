package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.Objects;
import java.util.Optional;

/** {@code (let | var) name [: Type] = value}. */
public record Binding(
    Token name, boolean mutable, Optional<TypeRef> annotation, Expression value, Span span)
    implements Expression {
  public Binding {
    Objects.requireNonNull(name);
    Objects.requireNonNull(annotation);
    Objects.requireNonNull(value);
    Objects.requireNonNull(span);
  }
}
