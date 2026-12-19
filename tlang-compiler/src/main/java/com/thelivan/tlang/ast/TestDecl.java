package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.Objects;

/** {@code [io] test "name" body}. */
public record TestDecl(boolean io, Token name, Block body, Span span) {
  public TestDecl {
    Objects.requireNonNull(name);
    Objects.requireNonNull(body);
    Objects.requireNonNull(span);
  }
}
