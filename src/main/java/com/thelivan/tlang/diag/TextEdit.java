package com.thelivan.tlang.diag;

import java.util.Objects;

/** Source edit replacing {@code span} with {@code replacement} (empty string for deletion). */
public record TextEdit(Span span, String replacement) {
  public TextEdit {
    Objects.requireNonNull(span, "span");
    Objects.requireNonNull(replacement, "replacement");
  }
}
