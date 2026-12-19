package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;

/**
 * One import. An empty {@code names} list imports a module under its last path segment; otherwise
 * the listed symbols are imported directly.
 */
public record ImportDecl(Token module, List<Token> names, Span span) {
  public ImportDecl {
    Objects.requireNonNull(module);
    names = List.copyOf(names);
    Objects.requireNonNull(span);
  }

  public boolean qualified() {
    return names.isEmpty();
  }

  public String alias() {
    String value = module.value();
    int dot = value.lastIndexOf('.');
    return dot < 0 ? value : value.substring(dot + 1);
  }
}
