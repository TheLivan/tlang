package com.thelivan.tlang.lexer;

import com.thelivan.tlang.diag.Span;
import java.util.Objects;

public record Token(TokenKind kind, String value, Span span) {
  public Token {
    Objects.requireNonNull(kind);
    Objects.requireNonNull(value);
    Objects.requireNonNull(span);
  }

  /** Decoded contents of a string literal or an interpolated text segment. */
  public String stringValue() {
    String text =
        switch (kind) {
          case STRING -> value.substring(1, value.length() - 1);
          case STRING_TEXT -> value;
          default -> throw new IllegalStateException("Expected a string token");
        };
    var result = new StringBuilder();
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\\') {
        i++;
        c =
            switch (text.charAt(i)) {
              case 'n' -> '\n';
              case 'r' -> '\r';
              case 't' -> '\t';
              default -> text.charAt(i);
            };
      }
      result.append(c);
    }
    return result.toString();
  }
}
