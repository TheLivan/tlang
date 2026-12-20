package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E105_CYCLIC_IMPORT;

import com.thelivan.tlang.ast.ImportDecl;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.parser.Parser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class Project {
  private record UnitFile(String expected, SourceModule ast, Problems problems, boolean parseOk) {}

  record Module(SourceModule ast, Symbols symbols, Checked checked) {
    List<Diagnostic> diagnostics() {
      return source().bag().diagnostics();
    }

    Problems source() {
      return symbols.problems;
    }
  }

  record Analysis(List<Diagnostic> diagnostics, List<Module> modules) {
    boolean hasErrors() {
      return diagnostics.stream().anyMatch(d -> d.severity() == Severity.ERROR);
    }
  }

  private Project() {}

  static Module analyze(String file, String source, boolean build) {
    var bag = new DiagnosticBag();
    SourceModule module = Parser.parseModule(file, source, bag);
    var problems = new Problems(file, source, bag);
    var symbols = new Symbols(module, problems);
    Checked checked =
        bag.hasErrors() ? Checked.empty() : new Checker(symbols, problems, build).check(module);
    return new Module(module, symbols, checked);
  }

  static Analysis inspect(Path path) throws IOException {
    if (Files.isDirectory(path)) {
      return analyze(path, false);
    }
    var module = analyze(path.toString(), Files.readString(path), false);
    return new Analysis(module.diagnostics(), List.of(module));
  }

  static Tlang.BuildResult build(Path root, Path output, Tlang.Mode mode) throws IOException {
    var analysis = analyze(root, true);
    if (!analysis.diagnostics().isEmpty()) {
      return new Tlang.BuildResult(analysis.diagnostics(), Optional.empty());
    }
    var generated =
        analysis.modules().stream()
            .map(
                module ->
                    new JavaEmitter(module.checked(), module.symbols()).emit(module.ast(), mode))
            .toList();
    return Tlang.compileModules(generated, output, mode == Tlang.Mode.RUN);
  }

  static List<Path> sourceFiles(Path root) throws IOException {
    List<Path> paths;
    try (var stream = Files.walk(root)) {
      paths =
          stream
              .filter(Files::isRegularFile)
              .filter(p -> p.getFileName().toString().endsWith(".tl"))
              .sorted(Comparator.comparing(p -> relative(root, p)))
              .toList();
    }
    if (paths.isEmpty()) {
      throw new IOException("no .tl source files found in directory: " + root);
    }
    return paths;
  }

  private static Analysis analyze(Path root, boolean build) throws IOException {
    var parsed = new ArrayList<UnitFile>();
    for (Path path : sourceFiles(root)) {
      String rel = relative(root, path);
      String expected = rel.substring(0, rel.length() - 3).replace('/', '.');
      String source = Files.readString(path, StandardCharsets.UTF_8);
      var bag = new DiagnosticBag();
      var problems = new Problems(path.toString(), source, bag);
      SourceModule ast = Parser.parseModule(path.toString(), source, bag);
      parsed.add(new UnitFile(expected, ast, problems, !bag.hasErrors()));
    }
    var known = new LinkedHashMap<String, UnitFile>();
    for (UnitFile file : parsed) {
      if (!file.parseOk() || file.ast().name().isEmpty()) {
        continue;
      }
      UnitFile previous = known.putIfAbsent(file.ast().name(), file);
      if (previous != null) {
        file.problems()
            .error(
                E104_DUPLICATE_DECLARATION,
                file.ast().nameSpan(),
                "Duplicate module '" + file.ast().name() + "'");
      }
      if (!file.ast().name().equals(file.expected())) {
        file.problems()
            .error(
                E004_SYNTAX_ERROR,
                file.ast().nameSpan(),
                "Module '"
                    + file.ast().name()
                    + "' does not match path (expected '"
                    + file.expected()
                    + "')");
      }
    }
    detectCycles(known);
    if (parsed.stream().anyMatch(file -> file.problems().bag().hasErrors())) {
      return new Analysis(diagnostics(parsed), List.of());
    }

    var project = new LinkedHashMap<String, Symbols>();
    for (UnitFile file : parsed) {
      project.put(file.ast().name(), new Symbols(file.ast(), file.problems(), project));
    }
    if (!Symbols.link(project.values())) {
      return new Analysis(diagnostics(parsed), List.of());
    }
    var checked = new ArrayList<Module>();
    for (UnitFile file : parsed) {
      Symbols symbols = project.get(file.ast().name());
      Checked result = new Checker(symbols, file.problems(), build).check(file.ast());
      checked.add(new Module(file.ast(), symbols, result));
    }
    return new Analysis(diagnostics(parsed), checked);
  }

  private static List<Diagnostic> diagnostics(List<UnitFile> files) {
    return files.stream().flatMap(file -> file.problems().bag().diagnostics().stream()).toList();
  }

  private static String relative(Path root, Path path) {
    return root.relativize(path).toString().replace('\\', '/');
  }

  private static void detectCycles(Map<String, UnitFile> modules) {
    var state = new HashMap<String, Integer>();
    for (String name : modules.keySet()) {
      if (!state.containsKey(name)) {
        detectCycle(name, modules, state, new ArrayList<>());
      }
    }
  }

  private static void detectCycle(
      String name, Map<String, UnitFile> modules, Map<String, Integer> state, List<String> stack) {
    state.put(name, 1);
    stack.add(name);
    UnitFile file = modules.get(name);
    if (file != null) {
      for (ImportDecl imp : file.ast().imports()) {
        String target = imp.module().value();
        if (!modules.containsKey(target)) {
          continue;
        }
        Integer targetState = state.get(target);
        if (targetState == null) {
          detectCycle(target, modules, state, stack);
        } else if (targetState == 1) {
          int index = stack.indexOf(target);
          var chain = new ArrayList<>(stack.subList(index, stack.size()));
          chain.add(target);
          file.problems()
              .error(
                  E105_CYCLIC_IMPORT,
                  imp.module().span(),
                  "Cyclic import: " + String.join(" -> ", chain));
        }
      }
    }
    stack.remove(stack.size() - 1);
    state.put(name, 2);
  }
}
