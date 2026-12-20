package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E101_UNKNOWN_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E203_WRONG_ARITY;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.SuggestedFix;
import com.thelivan.tlang.lexer.Token;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

final class Problems {
  private final String file;
  private final String source;
  private final DiagnosticBag bag;
  private List<String> sourceLines;

  Problems(String file, String source, DiagnosticBag bag) {
    this.file = file;
    this.source = source;
    this.bag = bag;
  }

  String file() {
    return file;
  }

  DiagnosticBag bag() {
    return bag;
  }

  String text(Span span) {
    // An outline reads many spans from the same file. Index its lines only once.
    if (sourceLines == null) {
      sourceLines = source.lines().toList();
    }
    var lines = sourceLines.subList(span.startLine() - 1, span.endLine());
    int start = lines.getFirst().offsetByCodePoints(0, span.startCol() - 1);
    int end = lines.getLast().offsetByCodePoints(0, span.endCol() - 1);
    String text = String.join("\n", lines);
    return text.substring(start, text.length() - lines.getLast().length() + end);
  }

  void error(ErrorCode code, Span span, String message) {
    report(code, span, message, "", "", List.of());
  }

  void report(
      ErrorCode code,
      Span span,
      String message,
      String expected,
      String found,
      List<String> candidates,
      SuggestedFix... fixes) {
    bag.add(
        new Diagnostic(
            code,
            Severity.ERROR,
            file,
            span,
            message,
            expected,
            found,
            candidates,
            List.of(fixes)));
  }

  Type unknown(Token token, Collection<String> names) {
    return unknown(token.value(), token.span(), names);
  }

  Type unknown(String value, Span span, Collection<String> names) {
    var candidates =
        names.stream()
            .filter(n -> distance(n, value) <= 2)
            .sorted(Comparator.comparingInt((String n) -> distance(n, value)).thenComparing(n -> n))
            .limit(3)
            .toList();
    report(E101_UNKNOWN_SYMBOL, span, "Unknown symbol '" + value + "'", "", value, candidates);
    return Type.UNKNOWN;
  }

  private static int distance(String a, String b) {
    if (Math.abs(a.length() - b.length()) > 2) {
      return 3;
    }
    int[] row = new int[b.length() + 1];
    for (int j = 0; j < row.length; j++) {
      row[j] = j;
    }
    for (int i = 1; i <= a.length(); i++) {
      int previous = row[0];
      row[0] = i;
      for (int j = 1; j < row.length; j++) {
        int old = row[j];
        row[j] =
            Math.min(
                1 + Math.min(old, row[j - 1]),
                previous + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
        previous = old;
      }
    }
    return row[b.length()];
  }

  void mismatch(Span span, Type expected, Type actual) {
    if (!expected.equals(Type.UNKNOWN)
        && !actual.equals(Type.UNKNOWN)
        && !actual.equals(Type.NEVER)
        && !expected.equals(actual)) {
      report(
          E202_TYPE_MISMATCH,
          span,
          "Expected " + expected + ", found " + actual,
          expected.toString(),
          actual.toString(),
          List.of());
    }
  }

  boolean arity(Span span, int expected, int actual) {
    if (expected == actual) {
      return true;
    }
    report(
        E203_WRONG_ARITY,
        span,
        "Expected " + expected + " arguments, found " + actual,
        Integer.toString(expected),
        Integer.toString(actual),
        List.of());
    return false;
  }
}
