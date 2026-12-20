package com.thelivan.tlang;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.ImportDecl;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Source excerpts in deterministic file and declaration order, without running the Java backend.
 */
public record SourceContext(List<Module> modules, List<Diagnostic> diagnostics) {
  public SourceContext {
    modules = List.copyOf(modules);
    diagnostics = List.copyOf(diagnostics);
  }

  public record Module(
      String name, String file, List<String> imports, List<Item> declarations, List<Test> tests) {
    public Module {
      imports = List.copyOf(imports);
      declarations = List.copyOf(declarations);
      tests = List.copyOf(tests);
    }
  }

  public record Item(String name, String kind, int line, String source) {}

  public record Test(String name, int line, String source) {}

  public static SourceContext outline(Path path, boolean compact) throws IOException {
    var analysis = Project.inspect(path);
    if (analysis.hasErrors()) {
      return new SourceContext(List.of(), analysis.diagnostics());
    }
    var modules = analysis.modules().stream().map(m -> outline(m, compact)).toList();
    return new SourceContext(modules, analysis.diagnostics());
  }

  private static Module outline(Project.Module module, boolean compact) {
    var ast = module.ast();
    var items =
        ast.declarations().stream()
            .map(d -> item(d, Outline.signature(d, module.source(), compact)))
            .toList();
    var imports = ast.imports().stream().map(i -> importText(i, name -> true)).toList();
    var tests =
        ast.tests().stream()
            .map(
                t ->
                    new Test(
                        t.name().stringValue(),
                        t.span().startLine(),
                        (t.io() ? "io test " : "test ") + t.name().value()))
            .toList();
    return new Module(ast.name(), module.source().file(), imports, items, tests);
  }

  public static SourceContext slice(Path path, String selector, int depth) throws IOException {
    int separator = selector.indexOf("::");
    if (depth < 0 || separator <= 0 || separator + 2 >= selector.length()) {
      throw new IllegalArgumentException("Expected module::symbol and a non-negative depth");
    }
    var analysis = Project.inspect(path);
    if (analysis.hasErrors()) {
      return new SourceContext(List.of(), analysis.diagnostics());
    }
    String moduleName = selector.substring(0, separator);
    String symbol = selector.substring(separator + 2);
    var owner =
        analysis.modules().stream().filter(m -> m.ast().name().equals(moduleName)).findFirst();
    if (owner.isEmpty() || !owner.get().symbols().declarations.containsKey(symbol)) {
      var bag = new DiagnosticBag();
      var problems = new Problems("<selector>", selector, bag);
      if (owner.isEmpty()) {
        problems.unknown(selector, new Span(1, 1, 1, selector.length() + 1), List.of());
      } else {
        problems.unknown(
            symbol,
            new Span(1, separator + 3, 1, selector.length() + 1),
            owner.get().symbols().declarations.keySet());
      }
      return new SourceContext(List.of(), bag.diagnostics());
    }
    return new SourceContext(
        new Slice(analysis.modules()).select(selector, depth), analysis.diagnostics());
  }

  static Item item(Declaration decl, String source) {
    String kind =
        switch (decl) {
          case Declaration.Function ignored -> "fn";
          case Declaration.Struct ignored -> "record";
          case Declaration.Sum ignored -> "enum";
          case Declaration.Const ignored -> "let";
        };
    return new Item(decl.name().value(), kind, decl.span().startLine(), source);
  }

  static String importText(ImportDecl imp, Predicate<String> used) {
    String name = "import " + imp.module().value();
    if (imp.qualified()) {
      return name;
    }
    String members =
        imp.names().stream().map(Token::value).filter(used).collect(Collectors.joining(", "));
    return members.isEmpty() ? "" : name + ".{" + members + "}";
  }
}
