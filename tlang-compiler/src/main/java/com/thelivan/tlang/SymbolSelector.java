package com.thelivan.tlang;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.Span;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/** A top-level declaration addressed by its module and name. */
public record SymbolSelector(String module, String name) {
  private static final Pattern FORMAT =
      Pattern.compile(
          "([a-z_][a-zA-Z0-9_]*(?:[.][a-z_][a-zA-Z0-9_]*)*+)::([a-zA-Z_][a-zA-Z0-9_]*)");

  public static boolean isValid(String selector) {
    return FORMAT.matcher(selector).matches();
  }

  static SymbolSelector parse(String selector) {
    var match = FORMAT.matcher(selector);
    if (!match.matches()) {
      throw new IllegalArgumentException("Expected module::symbol");
    }
    return new SymbolSelector(match.group(1), match.group(2));
  }

  List<Diagnostic> unknown(Collection<String> candidates) {
    return unknown(name, candidates);
  }

  List<Diagnostic> unknownModule() {
    return unknown(module + "::" + name, List.of());
  }

  private List<Diagnostic> unknown(String value, Collection<String> candidates) {
    var bag = new DiagnosticBag();
    String selector = module + "::" + name;
    var problems = new Problems("<selector>", selector, bag);
    int end = selector.length() + 1;
    problems.unknown(value, new Span(1, end - value.length(), 1, end), candidates);
    return bag.diagnostics();
  }
}
