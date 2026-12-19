package com.thelivan.tlang.ast;

import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;

/** An enum variant; a unit variant has no fields. */
public record Variant(Token name, List<Parameter> fields) {
  public Variant {
    Objects.requireNonNull(name);
    fields = List.copyOf(fields);
  }
}
