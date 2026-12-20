package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.parser.Parser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Replaces one declaration after parsing both the input and the resulting source file. */
public final class SymbolReplacer {
  private SymbolReplacer() {}

  public static List<Diagnostic> replace(Path path, String selector, String input)
      throws IOException {
    var target = SymbolSelector.parse(selector);
    var bag = new DiagnosticBag();
    var replacement = new Problems("<stdin>", input, bag);
    var parsed = Parser.parseDeclaration(replacement.file(), input, bag);
    if (parsed.isEmpty()) {
      return bag.diagnostics();
    }
    var next = parsed.get();
    if (!next.name().value().equals(target.name())) {
      replacement.report(
          E004_SYNTAX_ERROR,
          next.name().span(),
          "Expected a declaration named '" + target.name() + "'",
          target.name(),
          next.name().value(),
          List.of());
      return bag.diagnostics();
    }

    Path file = path;
    if (Files.isDirectory(path)) {
      file = path.resolve(target.module().replace('.', '/') + ".tl");
      if (Files.notExists(file)) {
        return target.unknownModule();
      }
      if (!file.toRealPath().startsWith(path.toRealPath())) {
        throw new IOException("Module resolves outside the source directory: " + file);
      }
    }
    String original = SourceEdit.read(file);
    var source = new Problems(file.toString(), original, bag);
    var module = Parser.parseModule(source.file(), original, bag);
    if (bag.hasErrors()) {
      return bag.diagnostics();
    }
    if (!module.name().equals(target.module())) {
      return target.unknownModule();
    }
    var matches =
        module.declarations().stream().filter(d -> d.name().value().equals(target.name())).toList();
    if (matches.isEmpty()) {
      return target.unknown(module.declarations().stream().map(d -> d.name().value()).toList());
    }
    if (matches.size() > 1) {
      source.error(
          E104_DUPLICATE_DECLARATION,
          matches.get(1).name().span(),
          "Ambiguous declaration '" + target.name() + "'");
      return bag.diagnostics();
    }

    String updated = source.replace(matches.getFirst().span(), replacement.text(next.span()));
    if (!updated.equals(original)) {
      Parser.parseModule(source.file(), updated, bag);
      if (!bag.hasErrors()) {
        new SourceEdit(file, original, updated).writeAtomically();
      }
    }
    return bag.diagnostics();
  }
}
