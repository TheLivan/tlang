package com.thelivan.tlang;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.parser.Parser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Syntax-only formatting. Plan the whole input before replacing any file. */
public final class SourceFormatter {
  public record Result(List<Path> changed, List<Diagnostic> diagnostics) {
    public Result {
      changed = List.copyOf(changed);
      diagnostics = List.copyOf(diagnostics);
    }
  }

  private SourceFormatter() {}

  public static Result format(Path path, boolean check) throws IOException {
    var files = Files.isDirectory(path) ? Project.sourceFiles(path) : List.of(path);
    var edits = new ArrayList<SourceEdit>();
    var diagnostics = new ArrayList<Diagnostic>();
    for (Path file : files) {
      String source = SourceEdit.read(file);
      var bag = new DiagnosticBag();
      var module = Parser.parseModule(file.toString(), source, bag);
      diagnostics.addAll(bag.diagnostics());
      if (!bag.hasErrors()) {
        String formatted = Layout.format(module, source);
        if (!formatted.equals(source)) {
          edits.add(new SourceEdit(file, source, formatted));
        }
      }
    }
    if (diagnostics.stream().anyMatch(d -> d.severity() == Severity.ERROR)) {
      return new Result(List.of(), diagnostics);
    }
    if (!check) {
      for (var edit : edits) {
        edit.writeAtomically();
      }
    }
    return new Result(edits.stream().map(SourceEdit::file).toList(), diagnostics);
  }
}
