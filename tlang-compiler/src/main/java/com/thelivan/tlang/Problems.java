package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E101_UNKNOWN_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E203_WRONG_ARITY;
import static com.thelivan.tlang.diag.ErrorCode.E301_IMPURE_CALL;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.SuggestedFix;
import com.thelivan.tlang.lexer.Token;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

final class Problems {
  private static final Pattern LINE_BREAK = Pattern.compile("\\r\\n?|\\n");

  private final String file;
  private final String source;
  private final DiagnosticBag bag;
  private List<Integer> lineStarts;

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

  private int offset(int line, int column) {
    // Keep original offsets even for CRLF and non-BMP characters.
    if (lineStarts == null) {
      lineStarts = new ArrayList<>();
      lineStarts.add(0);
      var breaks = LINE_BREAK.matcher(source);
      while (breaks.find()) {
        lineStarts.add(breaks.end());
      }
    }
    return source.offsetByCodePoints(lineStarts.get(line - 1), column - 1);
  }

  String text(Span span) {
    return source
        .substring(offset(span.startLine(), span.startCol()), offset(span.endLine(), span.endCol()))
        .replace("\r\n", "\n")
        .replace('\r', '\n');
  }

  static String newline(String source) {
    var breaks = LINE_BREAK.matcher(source);
    return breaks.find() ? breaks.group() : "\n";
  }

  String replace(Span span, String text) {
    return source.substring(0, offset(span.startLine(), span.startCol()))
        + text.replace("\n", newline(source))
        + source.substring(offset(span.endLine(), span.endCol()));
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
    if (matches(expected, actual)) {
      return;
    }
    if (expected.isPureFn()
        && actual.isIoFn()
        && expected.arguments().size() == actual.arguments().size()
        && argsMatch(expected.arguments(), actual.arguments())) {
      report(
          E301_IMPURE_CALL,
          span,
          "Cannot pass " + actual + " where pure " + expected + " is expected",
          expected.toString(),
          actual.toString(),
          List.of());
      return;
    }
    report(
        E202_TYPE_MISMATCH,
        span,
        "Expected " + expected + ", found " + actual,
        expected.toString(),
        actual.toString(),
        List.of());
  }

  static boolean matches(Type expected, Type actual) {
    if (expected.equals(Type.UNKNOWN)
        || actual.equals(Type.UNKNOWN)
        || actual.equals(Type.NEVER)
        || expected.equals(actual)) {
      return true;
    }
    if (expected.isIoFn()
        && actual.isPureFn()
        && expected.arguments().size() == actual.arguments().size()) {
      return argsMatch(expected.arguments(), actual.arguments());
    }
    return invariantMatch(expected, actual);
  }

  private static boolean invariantMatch(Type expected, Type actual) {
    if (expected.equals(Type.UNKNOWN)
        || actual.equals(Type.UNKNOWN)
        || actual.equals(Type.NEVER)
        || expected.equals(actual)) {
      return true;
    }
    return expected.module().equals(actual.module())
        && expected.name().equals(actual.name())
        && expected.arguments().size() == actual.arguments().size()
        && argsMatch(expected.arguments(), actual.arguments());
  }

  private static boolean argsMatch(List<Type> expected, List<Type> actual) {
    for (int i = 0; i < expected.size(); i++) {
      if (!invariantMatch(expected.get(i), actual.get(i))) {
        return false;
      }
    }
    return true;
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
