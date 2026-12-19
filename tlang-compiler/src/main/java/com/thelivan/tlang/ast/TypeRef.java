package com.thelivan.tlang.ast;

import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;

/** A named type with optional type arguments, e.g. {@code List[Int]}. */
public record TypeRef(Token name, List<TypeRef> arguments) {
  public TypeRef {
    Objects.requireNonNull(name);
    arguments = List.copyOf(arguments);
  }
}
