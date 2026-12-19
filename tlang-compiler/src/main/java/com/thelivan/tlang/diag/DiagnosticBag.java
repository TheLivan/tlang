package com.thelivan.tlang.diag;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Mutable collector for diagnostics emitted during compilation phases. */
public final class DiagnosticBag {
  private final List<Diagnostic> diagnostics = new ArrayList<>();
  private boolean hasErrors;

  public void add(Diagnostic diagnostic) {
    Objects.requireNonNull(diagnostic, "diagnostic");
    diagnostics.add(diagnostic);
    if (diagnostic.severity() == Severity.ERROR) {
      hasErrors = true;
    }
  }

  public List<Diagnostic> diagnostics() {
    return List.copyOf(diagnostics);
  }

  public boolean hasErrors() {
    return hasErrors;
  }
}
