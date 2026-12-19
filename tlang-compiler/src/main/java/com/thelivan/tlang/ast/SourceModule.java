package com.thelivan.tlang.ast;

import com.thelivan.tlang.lexer.Token;
import java.util.List;
import java.util.Objects;

/** One source file. Import tokens hold the full dotted path, e.g. {@code std.io}. */
public record SourceModule(String name, List<Token> imports, List<Declaration> declarations) {
  public SourceModule {
    Objects.requireNonNull(name);
    imports = List.copyOf(imports);
    declarations = List.copyOf(declarations);
  }
}
