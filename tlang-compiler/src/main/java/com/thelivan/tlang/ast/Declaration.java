package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;

/** A top-level declaration. */
public sealed interface Declaration
    permits Declaration.Struct, Declaration.Sum, Declaration.Function, Declaration.Const {

  Token name();

  boolean exported();

  Span span();

  /** {@code record}. */
  record Struct(
      boolean exported, Token name, List<Token> typeParams, List<Parameter> fields, Span span)
      implements Declaration {
    public Struct {
      Objects.requireNonNull(name);
      typeParams = List.copyOf(typeParams);
      fields = List.copyOf(fields);
      Objects.requireNonNull(span);
    }
  }

  /** {@code enum}. */
  record Sum(
      boolean exported, Token name, List<Token> typeParams, List<Variant> variants, Span span)
      implements Declaration {
    public Sum {
      Objects.requireNonNull(name);
      typeParams = List.copyOf(typeParams);
      variants = List.copyOf(variants);
      Objects.requireNonNull(span);
    }
  }

  /** {@code fn} or {@code io fn}; {@code keyword} is the {@code fn} token. */
  record Function(
      boolean exported,
      Token name,
      Token keyword,
      boolean io,
      List<Token> typeParams,
      List<Parameter> parameters,
      TypeRef result,
      List<Expression> requires,
      List<Expression> ensures,
      Block body,
      Span span)
      implements Declaration {
    public Function {
      Objects.requireNonNull(name);
      Objects.requireNonNull(keyword);
      typeParams = List.copyOf(typeParams);
      parameters = List.copyOf(parameters);
      Objects.requireNonNull(result);
      requires = List.copyOf(requires);
      ensures = List.copyOf(ensures);
      Objects.requireNonNull(body);
      Objects.requireNonNull(span);
    }
  }

  /** Module constant: {@code [pub] let NAME: Type = value}. */
  record Const(boolean exported, Token name, TypeRef type, Expression value, Span span)
      implements Declaration {
    public Const {
      Objects.requireNonNull(name);
      Objects.requireNonNull(type);
      Objects.requireNonNull(value);
      Objects.requireNonNull(span);
    }
  }
}
