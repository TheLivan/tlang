package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record Match(Expression subject, List<Arm> arms, Span span) implements Expression {
  public Match {
    Objects.requireNonNull(subject);
    arms = List.copyOf(arms);
    Objects.requireNonNull(span);
  }

  /**
   * One arm. {@code variant.value()} is the full dotted path ({@code Shape.Circle}) or {@code _}
   * for the wildcard; {@code bindings} are the positional binders ({@code _} included).
   */
  public record Arm(
      Token variant, List<Token> bindings, Optional<Expression> guard, Expression body) {
    public Arm {
      Objects.requireNonNull(variant);
      bindings = List.copyOf(bindings);
      Objects.requireNonNull(guard);
      Objects.requireNonNull(body);
    }
  }
}
