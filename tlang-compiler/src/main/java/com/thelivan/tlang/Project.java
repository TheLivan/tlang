package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E105_CYCLIC_IMPORT;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.ImportDecl;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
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
  private record UnitFile(
      Path path,
      String expected,
      String source,
      SourceModule ast,
      Problems problems,
      boolean parseOk) {}

  private record Module(UnitFile file, Symbols symbols, Checked checked) {}

  private record Analysis(List<Diagnostic> diagnostics, List<Module> modules, List<String> mains) {}

  private Project() {}

  static List<Diagnostic> check(Path root) throws IOException {
    return analyze(root, false).diagnostics();
  }

  static Tlang.BuildResult build(Path root, Path output, boolean failOnMultipleMains)
      throws IOException {
    var analysis = analyze(root, true);
    if (!analysis.diagnostics().isEmpty()) {
      return new Tlang.BuildResult(analysis.diagnostics(), Optional.empty());
    }
    if (failOnMultipleMains && analysis.mains().size() > 1) {
      throw new IOException(
          "Multiple main functions found: " + String.join(", ", analysis.mains()));
    }
    var javaFiles = new ArrayList<Path>();
    for (Module module : analysis.modules()) {
      var generated = new JavaEmitter(module.checked(), module.symbols()).emit(module.file().ast());
      String relative = generated.className().replace('.', '/');
      Path java = output.resolve("sources").resolve(relative + ".java");
      Files.createDirectories(java.getParent());
      Files.writeString(java, generated.source());
      Files.writeString(java.resolveSibling(java.getFileName() + ".map.tsv"), generated.lineMap());
      javaFiles.add(java);
    }
    Tlang.compile(javaFiles, output);
    Optional<String> main =
        analysis.mains().size() == 1 ? Optional.of(analysis.mains().getFirst()) : Optional.empty();
    return new Tlang.BuildResult(List.of(), main);
  }

  private static Analysis analyze(Path root, boolean build) throws IOException {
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
    var parsed = new ArrayList<UnitFile>();
    for (Path path : paths) {
      String rel = relative(root, path);
      String expected = rel.substring(0, rel.length() - 3).replace('/', '.');
      String source = Files.readString(path, StandardCharsets.UTF_8);
      var bag = new DiagnosticBag();
      var problems = new Problems(path.toString(), source, bag);
      SourceModule ast = Parser.parseModule(path.toString(), source, bag);
      parsed.add(new UnitFile(path, expected, source, ast, problems, !bag.hasErrors()));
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
    var diagnostics = new ArrayList<Diagnostic>();
    boolean errors = false;
    for (UnitFile file : parsed) {
      diagnostics.addAll(file.problems().bag().diagnostics());
      errors |= file.problems().bag().hasErrors();
    }
    if (errors) {
      return new Analysis(diagnostics, List.of(), List.of());
    }

    var project = new LinkedHashMap<String, Symbols>();
    var modules = new ArrayList<Module>();
    for (UnitFile file : parsed) {
      var symbols = new Symbols(file.ast(), file.problems(), project);
      project.put(file.ast().name(), symbols);
      modules.add(new Module(file, symbols, Checked.empty()));
    }
    for (Module module : modules) {
      module.symbols().link();
    }
    var checked = new ArrayList<Module>();
    for (Module module : modules) {
      Checked result =
          module.file().problems().bag().hasErrors()
              ? Checked.empty()
              : new Checker(module.symbols(), module.file().problems(), build)
                  .check(module.file().ast());
      checked.add(new Module(module.file(), module.symbols(), result));
    }
    var diagnosticsAfter = new ArrayList<Diagnostic>();
    for (Module module : checked) {
      diagnosticsAfter.addAll(module.file().problems().bag().diagnostics());
    }
    var mains = new ArrayList<String>();
    for (Module module : checked) {
      for (Declaration decl : module.file().ast().declarations()) {
        if (decl instanceof Declaration.Function f
            && f.name().value().equals("main")
            && f.parameters().isEmpty()
            && module.symbols().type(f.result()).equals(Type.UNIT)) {
          mains.add(module.file().ast().name());
          break;
        }
      }
    }
    return new Analysis(diagnosticsAfter, checked, mains);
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
