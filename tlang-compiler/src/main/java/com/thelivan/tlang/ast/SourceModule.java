package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import java.util.List;
import java.util.Objects;

/** One source file. */
public record SourceModule(
    String name,
    Span nameSpan,
    List<ImportDecl> imports,
    List<Declaration> declarations,
    List<TestDecl> tests) {
  public SourceModule {
    Objects.requireNonNull(name);
    Objects.requireNonNull(nameSpan);
    imports = List.copyOf(imports);
    declarations = List.copyOf(declarations);
    tests = List.copyOf(tests);
  }
}
