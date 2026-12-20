package com.thelivan.tlang.lexer;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.SuggestedFix;
import com.thelivan.tlang.diag.TextEdit;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** Streaming lexer. Token values retain their original spelling, including escapes. */
public final class Lexer {
  private record Mark(int offset, int line, int column) {}

  private record Interpolation(Mark quote, Mark opening, int braceDepth) {}

  private final String file;
  private final String source;
  private final DiagnosticBag diagnostics;
  private final Consumer<Token> comments;
  private final Newlines newlines = new Newlines(this::rawToken);
  private final ArrayDeque<Interpolation> interpolations = new ArrayDeque<>();
  private final ArrayDeque<Token> queued = new ArrayDeque<>();
  private int braceDepth;
  private int offset;
  private int line = 1;
  private int column = 1;

  public Lexer(String file, String source, DiagnosticBag diagnostics) {
    this(file, source, diagnostics, null);
  }

  /** Reports complete comments in source order without adding them to the parser's token stream. */
  public Lexer(String file, String source, DiagnosticBag diagnostics, Consumer<Token> comments) {
    this.file = Objects.requireNonNull(file);
    this.source = Objects.requireNonNull(source);
    this.diagnostics = Objects.requireNonNull(diagnostics);
    this.comments = comments;
  }

  public Token next() {
    return newlines.next();
  }

  private Token rawToken() {
    if (!queued.isEmpty()) {
      return queued.removeFirst();
    }
    while (offset < source.length()) {
      Mark start = mark();
      int ch = advance();
      if (ch == ' ' || ch == '\t' || ch == '\f') {
        continue;
      }
      if (ch == '/' && take('/')) {
        while (peek() != -1 && !newline(peek())) {
          advance();
        }
        if (comments != null) {
          comments.accept(token(TokenKind.COMMENT, start));
        }
        continue;
      }
      if (ch == '/' && take('*')) {
        blockComment(start);
        if (!queued.isEmpty()) {
          return queued.removeFirst();
        }
        continue;
      }
      if (ch == '"') {
        string(start, true);
        return queued.removeFirst();
      }
      if (ch == '}'
          && !interpolations.isEmpty()
          && interpolations.peek().braceDepth == braceDepth) {
        Token end = token(TokenKind.INTERPOLATION_END, start);
        string(interpolations.pop().quote, false);
        return end;
      }
      if (letter(ch)) {
        while (letter(peek()) || digit(peek())) {
          advance();
        }
        String text = source.substring(start.offset, offset);
        return new Token(TokenKind.word(text), text, span(start));
      }
      TokenKind kind = digit(ch) ? number() : punctuation(ch);
      if (kind == TokenKind.LEFT_BRACE || kind == TokenKind.MAP_OPEN) {
        braceDepth++;
      } else if (kind == TokenKind.RIGHT_BRACE && braceDepth > 0) {
        braceDepth--;
      }
      Token token = token(kind, start);
      if (kind == TokenKind.ERROR) {
        unexpected(token);
      }
      return token;
    }
    if (!interpolations.isEmpty()) {
      return unterminated(interpolations.peek().opening, "interpolation", "}");
    }
    return token(TokenKind.EOF, mark());
  }

  private TokenKind punctuation(int ch) {
    return switch (ch) {
      case '\r', '\n' -> TokenKind.NL;
      case '+' -> TokenKind.PLUS;
      case '-' -> take('>') ? TokenKind.ARROW : TokenKind.MINUS;
      case '*' -> TokenKind.STAR;
      case '/' -> TokenKind.SLASH;
      case '%' -> TokenKind.PERCENT;
      case '(' -> TokenKind.LEFT_PAREN;
      case ')' -> TokenKind.RIGHT_PAREN;
      case '[' -> TokenKind.LEFT_BRACKET;
      case ']' -> TokenKind.RIGHT_BRACKET;
      case '{' -> TokenKind.LEFT_BRACE;
      case '}' -> TokenKind.RIGHT_BRACE;
      case '#' -> take('{') ? TokenKind.MAP_OPEN : TokenKind.ERROR;
      case ',' -> TokenKind.COMMA;
      case '.' -> TokenKind.DOT;
      case ':' -> TokenKind.COLON;
      case '?' -> TokenKind.QUESTION;
      case '=' -> take('=') ? TokenKind.EQUAL_EQUAL : TokenKind.EQUAL;
      case '!' -> take('=') ? TokenKind.BANG_EQUAL : TokenKind.BANG;
      case '<' -> take('=') ? TokenKind.LESS_EQUAL : TokenKind.LESS;
      case '>' -> take('=') ? TokenKind.GREATER_EQUAL : TokenKind.GREATER;
      case '&' -> take('&') ? TokenKind.AND_AND : TokenKind.ERROR;
      case '|' -> take('>') ? TokenKind.PIPE : take('|') ? TokenKind.OR_OR : TokenKind.ERROR;
      default -> TokenKind.ERROR;
    };
  }

  private void blockComment(Mark opening) {
    int depth = 1;
    while (offset < source.length()) {
      Mark start = mark();
      int ch = advance();
      if (ch == '/' && take('*')) {
        depth++;
      } else if (ch == '*' && take('/')) {
        depth--;
        if (depth == 0) {
          if (comments != null) {
            comments.accept(token(TokenKind.COMMENT, opening));
          }
          return;
        }
      } else if (newline(ch) && queued.isEmpty()) {
        // Consecutive physical newlines collapse to a single separator.
        queued.add(token(TokenKind.NL, start));
      }
    }
    queued.clear();
    queued.add(unterminated(opening, "block comment", "*/"));
  }

  // A plain string stays a single token. Only split it once the first interpolation appears.
  private void string(Mark quote, boolean first) {
    Mark text = mark();
    while (offset < source.length() && !newline(peek())) {
      Mark start = mark();
      int ch = advance();
      if (ch == '\\') {
        if (peek() == -1 || newline(peek())) {
          break;
        }
        if ("\\\"$nrt".indexOf(advance()) < 0) {
          unexpected(token(TokenKind.ERROR, start));
        }
      } else if (ch == '"') {
        if (first) {
          queued.add(token(TokenKind.STRING, quote));
        } else {
          stringText(text, start);
          queued.add(token(TokenKind.STRING_END, start));
        }
        return;
      } else if (ch == '$' && take('{')) {
        if (first) {
          queued.add(token(TokenKind.STRING_START, quote, text));
        }
        stringText(text, start);
        queued.add(token(TokenKind.INTERPOLATION_START, start));
        interpolations.push(new Interpolation(quote, start, braceDepth));
        return;
      }
    }
    queued.add(unterminated(quote, "string", "\""));
  }

  private void stringText(Mark start, Mark end) {
    if (start.offset < end.offset) {
      queued.add(token(TokenKind.STRING_TEXT, start, end));
    }
  }

  private void unexpected(Token token) {
    Span span = token.span();
    if (token.value().equals(";")) {
      diagnostics.add(
          new Diagnostic(
              ErrorCode.E003_SEMICOLON_FORBIDDEN,
              Severity.ERROR,
              file,
              span,
              "Semicolons are not allowed",
              "",
              ";",
              List.of(),
              List.of(new SuggestedFix("Remove semicolon", new TextEdit(span, "")))));
    } else {
      diagnostics.add(
          new Diagnostic(
              ErrorCode.E001_UNEXPECTED_CHAR,
              Severity.ERROR,
              file,
              span,
              "Unexpected character '" + token.value() + "'",
              "",
              token.value(),
              List.of(),
              List.of()));
    }
  }

  private Token unterminated(Mark start, String construct, String expected) {
    Token error = token(TokenKind.ERROR, start);
    if (peek() == -1) {
      interpolations.clear();
    }
    diagnostics.add(
        new Diagnostic(
            ErrorCode.E002_UNTERMINATED_LITERAL,
            Severity.ERROR,
            file,
            error.span(),
            "Unterminated " + construct,
            expected,
            peek() == -1 ? "EOF" : "NL",
            List.of(),
            List.of()));
    return error;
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

  private static boolean newline(int ch) {
    return ch == '\r' || ch == '\n';
  }

  private Mark mark() {
    return new Mark(offset, line, column);
  }

  private Span span(Mark start) {
    return new Span(start.line, start.column, line, column);
  }

  private Token token(TokenKind kind, Mark start) {
    return new Token(kind, source.substring(start.offset, offset), span(start));
  }

  private Token token(TokenKind kind, Mark start, Mark end) {
    return new Token(
        kind,
        source.substring(start.offset, end.offset),
        new Span(start.line, start.column, end.line, end.column));
  }

  private int peek() {
    return offset < source.length() ? source.codePointAt(offset) : -1;
  }

  private boolean take(char ch) {
    if (peek() != ch) {
      return false;
    }
    advance();
    return true;
  }

  private int advance() {
    int ch = source.codePointAt(offset);
    offset += Character.charCount(ch);
    if (newline(ch)) {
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
