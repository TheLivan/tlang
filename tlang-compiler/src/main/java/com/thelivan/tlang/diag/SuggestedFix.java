package com.thelivan.tlang.diag;

import java.util.Objects;

public record SuggestedFix(String description, TextEdit edit) {
  public SuggestedFix {
    Objects.requireNonNull(description, "description");
    if (description.isBlank()) {
      throw new IllegalArgumentException("description must not be blank");
    }
    Objects.requireNonNull(edit, "edit");
  }
}
