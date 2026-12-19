package com.thelivan.tlang.lexer;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.SuggestedFix;
import com.thelivan.tlang.diag.TextEdit;
import java.util.List;
import java.util.Objects;

/** Tokenizes the arithmetic subset. The cursor always points at the next code point. */
public final class Lexer {
  private final String file;
  private final String source;
  private final DiagnosticBag diagnostics;
  private int offset;
  private int line = 1;
  private int column = 1;

  public Lexer(String file, String source, DiagnosticBag diagnostics) {
    this.file = Objects.requireNonNull(file);
    this.source = Objects.requireNonNull(source);
    this.diagnostics = Objects.requireNonNull(diagnostics);
  }

  public Token next() {
    while (offset < source.length()) {
      int start = offset;
      int startLine = line;
      int startColumn = column;
      int ch = advance();
      TokenKind kind;
      switch (ch) {
        case ' ', '\t', '\f', '\n', '\r' -> { continue; }
        case '+' -> kind = TokenKind.PLUS;
        case '-' -> kind = TokenKind.MINUS;
        case '*' -> kind = TokenKind.STAR;
        case '%' -> kind = TokenKind.PERCENT;
        case '(' -> kind = TokenKind.LEFT_PAREN;
        case ')' -> kind = TokenKind.RIGHT_PAREN;
        case '/' -> {
          if (peek() == '/') {
            while (peek() != -1 && peek() != '\r' && peek() != '\n') {
              advance();
            }
            continue;
          }
          if (peek() == '*') {
            if (skipBlockComment()) {
              continue;
            }
            kind = TokenKind.ERROR;
          } else {
            kind = TokenKind.SLASH;
          }
        }
        default -> {
          if (digit(ch)) {
            kind = number();
          } else if (letter(ch)) {
            while (letter(peek()) || digit(peek())) {
              advance();
            }
            kind = TokenKind.IDENT;
          } else {
            kind = TokenKind.ERROR;
          }
        }
      }
      var token = new Token(kind, source.substring(start, offset),
          new Span(startLine, startColumn, line, column));
      if (kind == TokenKind.ERROR) {
        report(ch, token);
      }
      return token;
    }
    return new Token(TokenKind.EOF, "", new Span(line, column, line, column));
  }

  private void report(int ch, Token token) {
    Span span = token.span();
    var diagnostic = switch (ch) {
      case ';' -> new Diagnostic(ErrorCode.E003_SEMICOLON_FORBIDDEN, Severity.ERROR, file, span,
          "Semicolons are not allowed", "", ";", List.of(),
          List.of(new SuggestedFix("Remove semicolon", new TextEdit(span, ""))));
      case '/' -> new Diagnostic(ErrorCode.E002_UNTERMINATED_LITERAL, Severity.ERROR, file, span,
          "Unterminated block comment", "*/", "EOF", List.of(), List.of());
      default -> new Diagnostic(ErrorCode.E001_UNEXPECTED_CHAR, Severity.ERROR, file, span,
          "Unexpected character '" + token.value() + "'", "", token.value(), List.of(), List.of());
    };
    diagnostics.add(diagnostic);
  }

  private boolean skipBlockComment() {
    advance(); // Opening '*' after '/'.
    int depth = 1;
    while (offset < source.length()) {
      int ch = advance();
      if (ch == '/' && peek() == '*') {
        advance();
        depth++;
      } else if (ch == '*' && peek() == '/') {
        advance();
        if (--depth == 0) {
          return true;
        }
      }
    }
    return false;
  }

  private TokenKind number() {
    remainingDigits();
    if (peek() == '.' && followedByDigit()) {
      advance();
      remainingDigits();
      return TokenKind.FLOAT;
    }
    return TokenKind.INT;
  }

  private void remainingDigits() {
    while (digit(peek()) || (peek() == '_' && followedByDigit())) {
      advance();
    }
  }

  private boolean followedByDigit() {
    return offset + 1 < source.length() && digit(source.charAt(offset + 1));
  }

  private static boolean digit(int ch) {
    return ch >= '0' && ch <= '9';
  }

  private static boolean letter(int ch) {
    return ch == '_' || ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z';
  }

  private int peek() {
    return offset < source.length() ? source.codePointAt(offset) : -1;
  }

  private int advance() {
    int ch = source.codePointAt(offset);
    offset += Character.charCount(ch);
    if (ch == '\r' || ch == '\n') {
      if (ch == '\r' && peek() == '\n') {
        offset++;
      }
      line++;
      column = 1;
    } else {
      column++;
    }
    return ch;
  }
}
