package com.thelivan.tlang.ast;

import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;

/** A top-level declaration. */
public sealed interface Declaration
    permits Declaration.Struct, Declaration.Sum, Declaration.Function {

  Token name();

  boolean exported();

  /** {@code record}. */
  record Struct(boolean exported, Token name, List<Parameter> fields) implements Declaration {
    public Struct {
      Objects.requireNonNull(name);
      fields = List.copyOf(fields);
    }
  }

  /** {@code enum}. */
  record Sum(boolean exported, Token name, List<Variant> variants) implements Declaration {
    public Sum {
      Objects.requireNonNull(name);
      variants = List.copyOf(variants);
    }
  }

  /** {@code fn} or {@code io fn}; {@code keyword} is the {@code fn} token. */
  record Function(
      boolean exported,
      Token name,
      Token keyword,
      boolean io,
      List<Parameter> parameters,
      TypeRef result,
      Block body)
      implements Declaration {
    public Function {
      Objects.requireNonNull(name);
      Objects.requireNonNull(keyword);
      parameters = List.copyOf(parameters);
      Objects.requireNonNull(result);
      Objects.requireNonNull(body);
    }
  }
}
