package com.thelivan.tlang.diag;

import java.util.List;
import java.util.Objects;

/**
 * Compiler diagnostic matching the JSON schema in SPEC.md §7.2. Use empty strings for {@code
 * expected} and {@code found} when not applicable.
 */
public record Diagnostic(
    ErrorCode code,
    Severity severity,
    String file,
    Span span,
    String message,
    String expected,
    String found,
    List<String> candidates,
    List<SuggestedFix> suggestedFixes) {

  public Diagnostic {
    Objects.requireNonNull(code, "code");
    Objects.requireNonNull(severity, "severity");
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(span, "span");
    Objects.requireNonNull(message, "message");
    if (message.isBlank()) {
      throw new IllegalArgumentException("message must not be blank");
    }
    Objects.requireNonNull(expected, "expected");
    Objects.requireNonNull(found, "found");
    candidates = List.copyOf(candidates);
    suggestedFixes = List.copyOf(suggestedFixes);
  }
}
