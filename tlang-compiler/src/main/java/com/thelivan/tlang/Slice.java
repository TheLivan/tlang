package com.thelivan.tlang;

import com.thelivan.tlang.ast.Binding;
import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.Parameter;
import com.thelivan.tlang.ast.TestDecl;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Follow resolved references, including those in contracts and the selected tests. */
final class Slice {
  private record References(Set<String> signature, Set<String> body) {}

  private final List<Project.Module> modules;
  private final Map<String, Integer> levels = new HashMap<>();
  private final ArrayDeque<String> pending = new ArrayDeque<>();
  private final Map<String, References> references = new HashMap<>();
  private final Map<TestDecl, Set<String>> tests = new IdentityHashMap<>();

  Slice(List<Project.Module> modules) {
    this.modules = modules;
    modules.forEach(this::index);
  }

  private void index(Project.Module module) {
    var ast = module.ast();
    var symbols = module.symbols();
    // Top-level items and contract clauses end at a newline. A body can start on
    // the signature line, but never on the same line as a contract expression.
    var regions = new TreeMap<Integer, Set<String>>();
    for (var decl : ast.declarations()) {
      var refs = new References(new HashSet<>(), new HashSet<>());
      references.put(ast.name() + "::" + decl.name().value(), refs);
      var header = refs.signature();
      switch (decl) {
        case Declaration.Function f -> {
          var tparams = Symbols.typeParamNames(f.typeParams());
          fields(header, symbols, f.parameters(), tparams);
          type(header, symbols.type(f.result(), tparams));
          regions.put(f.span().startLine(), header);
          regions.put(f.body().span().startLine(), refs.body());
        }
        case Declaration.Const c -> {
          type(header, symbols.type(c.type()));
          regions.put(c.span().startLine(), refs.body());
        }
        case Declaration.Struct s ->
            fields(header, symbols, s.fields(), Symbols.typeParamNames(s.typeParams()));
        case Declaration.Sum s -> {
          var tparams = Symbols.typeParamNames(s.typeParams());
          s.variants().forEach(v -> fields(header, symbols, v.fields(), tparams));
        }
      }
    }
    for (var test : ast.tests()) {
      var refs = new HashSet<String>();
      tests.put(test, refs);
      regions.put(test.span().startLine(), refs);
    }
    var checked = module.checked();
    checked
        .types()
        .forEach(
            (expr, inferred) -> {
              var refs = regions.floorEntry(expr.span().startLine()).getValue();
              type(refs, inferred);
              if (expr instanceof Binding b) {
                b.annotation().ifPresent(ref -> type(refs, symbols.type(ref)));
              }
              switch (checked.targets().get(expr)) {
                case Checked.Target.Function(var owner, var name, var ignored) ->
                    refs.add(owner + "::" + name);
                case Checked.Target.FunctionRef(var owner, var name) ->
                    refs.add(owner + "::" + name);
                case Checked.Target.Const(var owner, var name) -> refs.add(owner + "::" + name);
                case Checked.Target.Std(var fn) -> refs.add(fn.module() + "::" + fn.name());
                case Checked.Target.StdRef(var fn) -> refs.add(fn.module() + "::" + fn.name());
                case null, default -> {}
              }
            });
  }

  private static void fields(
      Set<String> refs, Symbols symbols, List<Parameter> fields, Set<String> typeParams) {
    fields.forEach(p -> type(refs, symbols.type(p.type(), typeParams)));
  }

  private static void type(Set<String> refs, Type type) {
    if (type.isVar()) {
      return;
    }
    if (!type.module().isEmpty()) {
      refs.add(type.module() + "::" + type.name());
    }
    type.arguments().forEach(arg -> type(refs, arg));
  }

  List<SourceContext.Module> select(String selector, int depth) {
    // -1 keeps the signature only. Its referenced types and contracts still need context.
    include(selector, depth);
    for (var refs : tests.values()) {
      if (refs.contains(selector)) {
        refs.forEach(key -> include(key, -1));
      }
    }
    while (!pending.isEmpty()) {
      String key = pending.remove();
      var refs = references.get(key);
      int level = levels.get(key);
      refs.signature().forEach(dep -> include(dep, Math.max(-1, level - 1)));
      if (level >= 0) {
        refs.body().forEach(dep -> include(dep, level - 1));
      }
    }
    return render(selector);
  }

  private void include(String key, int level) {
    if (references.containsKey(key) && (!levels.containsKey(key) || levels.get(key) < level)) {
      levels.put(key, level);
      pending.add(key);
    }
  }

  private List<SourceContext.Module> render(String selector) {
    var result = new ArrayList<SourceContext.Module>();
    for (var module : modules) {
      var ast = module.ast();
      var source = module.source();
      var items = new ArrayList<SourceContext.Item>();
      var selectedTests = new ArrayList<SourceContext.Test>();
      var used = new HashSet<String>();
      for (var decl : ast.declarations()) {
        String key = ast.name() + "::" + decl.name().value();
        if (!levels.containsKey(key)) {
          continue;
        }
        var refs = references.get(key);
        used.addAll(refs.signature());
        boolean full = levels.get(key) >= 0;
        if (full) {
          used.addAll(refs.body());
        }
        items.add(
            SourceContext.item(
                decl, full ? source.text(decl.span()) : Outline.signature(decl, source, false)));
      }
      for (var test : ast.tests()) {
        var refs = tests.get(test);
        if (refs.contains(selector)) {
          used.addAll(refs);
          selectedTests.add(
              new SourceContext.Test(
                  test.name().stringValue(), test.span().startLine(), source.text(test.span())));
        }
      }
      if (!items.isEmpty() || !selectedTests.isEmpty()) {
        var imports = new ArrayList<String>();
        for (var imp : ast.imports()) {
          String prefix = imp.module().value() + "::";
          if (used.stream().anyMatch(key -> key.startsWith(prefix))) {
            String text = SourceContext.importText(imp, name -> used.contains(prefix + name));
            if (!text.isEmpty()) {
              imports.add(text);
            }
          }
        }
        result.add(
            new SourceContext.Module(ast.name(), source.file(), imports, items, selectedTests));
      }
    }
    return result;
  }
}
