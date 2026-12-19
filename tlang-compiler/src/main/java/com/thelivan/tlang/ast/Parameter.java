package com.thelivan.tlang.ast;

import com.thelivan.tlang.lexer.Token;
import java.util.Objects;

/** A typed name: function parameter or record/variant field. */
public record Parameter(Token name, TypeRef type) {
  public Parameter {
    Objects.requireNonNull(name);
    Objects.requireNonNull(type);
  }
}
