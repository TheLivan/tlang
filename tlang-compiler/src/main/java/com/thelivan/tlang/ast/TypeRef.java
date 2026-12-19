package com.thelivan.tlang.ast;

import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** A named type with optional qualifier and type arguments, e.g. {@code tax.Box[List[Int]]}. */
public record TypeRef(Optional<Token> qualifier, Token name, List<TypeRef> arguments) {
  public TypeRef {
    Objects.requireNonNull(qualifier);
    Objects.requireNonNull(name);
    arguments = List.copyOf(arguments);
  }

  public TypeRef(Token name, List<TypeRef> arguments) {
    this(Optional.empty(), name, arguments);
  }
}
