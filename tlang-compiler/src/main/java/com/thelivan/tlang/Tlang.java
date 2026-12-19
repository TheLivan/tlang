package com.thelivan.tlang;

import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.parser.Parser;
import java.util.List;
import java.util.Map;

/** Entry points for checking a single source module. */
public final class Tlang {
  private Tlang() {}

  public static List<Diagnostic> check(String file, String source) {
    return analyze(file, source, false).diagnostics();
  }

  private record Analysis(
      SourceModule module,
      Symbols symbols,
      Map<Expression, Type> types,
      List<Diagnostic> diagnostics) {}

  private static Analysis analyze(String file, String source, boolean build) {
    var bag = new DiagnosticBag();
    SourceModule module = Parser.parseModule(file, source, bag);
    var problems = new Problems(file, bag);
    var symbols = new Symbols(module, problems);
    Map<Expression, Type> types =
        bag.hasErrors() ? Map.of() : new Checker(symbols, problems, build).check(module);
    return new Analysis(module, symbols, types, bag.diagnostics());
  }
}
