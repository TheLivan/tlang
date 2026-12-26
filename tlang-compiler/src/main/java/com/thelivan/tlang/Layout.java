package com.thelivan.tlang;

import static com.thelivan.tlang.lexer.TokenKind.*;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Lexer;
import com.thelivan.tlang.lexer.Token;
import com.thelivan.tlang.lexer.TokenKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The AST defines sections and bodies. Only gaps between original tokens may change. */
final class Layout {
  private record Start(int line, int column) {
    Start(Span span) {
      this(span.startLine(), span.startCol());
    }
  }

  // Bound whitespace growth for deeply nested, iteratively parsed expressions.
  private static final int MAX_INDENT = 200;

  private final List<Token> tokens = new ArrayList<>();
  private final BitSet separators = new BitSet();
  private final BitSet breaks = new BitSet();
  private final BitSet blank = new BitSet();
  private final BitSet tight = new BitSet();
  private final int[] indentation;

  private Layout(String source) {
    var bag = new DiagnosticBag();
    var lexer = new Lexer("", source, bag, tokens::add);
    boolean separator = false;
    for (Token token = lexer.next(); token.kind() != EOF; token = lexer.next()) {
      if (token.kind() == NL) {
        separator = true;
        continue;
      }
      // A newline before the first contract and at EOF is optional.
      if (separator && token.kind() != REQUIRES && token.kind() != ENSURES) {
        separators.set(tokens.size());
      }
      tokens.add(token);
      separator = false;
    }
    indentation = new int[tokens.size()];
    if (bag.hasErrors()) {
      throw new IllegalStateException("Formatting produced invalid tokens");
    }
  }

  static String format(SourceModule module, String source) {
    var layout = new Layout(source);
    layout.plan(module);
    String output = layout.render(Problems.newline(source));
    if (!source.equals(output) && !layout.sameTokens(new Layout(output))) {
      throw new IllegalStateException("Formatting changed tokens or statement boundaries");
    }
    return output;
  }

  private boolean sameTokens(Layout other) {
    if (!separators.equals(other.separators) || tokens.size() != other.tokens.size()) {
      return false;
    }
    for (int i = 0; i < tokens.size(); i++) {
      Token a = tokens.get(i);
      Token b = other.tokens.get(i);
      if (a.kind() != b.kind() || !a.value().equals(b.value())) {
        return false;
      }
    }
    return true;
  }

  private void plan(SourceModule module) {
    Set<Start> sections = new HashSet<>();
    Set<Start> bodies = new HashSet<>();
    for (var decl : module.declarations()) {
      sections.add(new Start(decl.span()));
      if (decl instanceof Declaration.Function function) {
        bodies.add(new Start(function.body().span()));
      }
    }
    for (var test : module.tests()) {
      sections.add(new Start(test.span()));
      bodies.add(new Start(test.body().span()));
    }

    var delimiters = new ArrayDeque<Integer>();
    boolean firstImport = true;
    boolean continuation = false;
    boolean contract = false;
    TokenKind previous = NL;
    for (int i = 0; i < tokens.size(); i++) {
      Token token = tokens.get(i);
      TokenKind kind = token.kind();
      if (i > 0) {
        int lines = gap(i);
        breaks.set(i, lines > 0);
        blank.set(i, lines > 1);
      }
      var start = new Start(token.span());
      if (kind == REQUIRES || kind == ENSURES) {
        contract = true;
        breaks.set(i);
      } else if (bodies.contains(start)) {
        contract = false;
      }
      indentation[i] =
          delimiters.size() + (contract ? 1 : 0) + (kind == PIPE || continuation ? 1 : 0);
      if (kind == COMMENT) {
        continue;
      }
      if ((kind == IMPORT && firstImport) || sections.contains(start)) {
        section(i);
        firstImport = false;
      }
      if (separators.get(i)) {
        previous = NL;
      }
      continuation = kind.continuesLine(previous.endsOperand());
      switch (kind) {
        case MINUS -> {
          if (!previous.endsOperand()) {
            tight.set(i + 1);
          }
        }
        case LEFT_BRACE, MAP_OPEN, LEFT_PAREN, LEFT_BRACKET -> {
          delimiters.push(i);
          if (previous == DOT) {
            tight.set(i + 1);
          }
        }
        case RIGHT_BRACE, RIGHT_PAREN, RIGHT_BRACKET -> {
          indentation[i]--;
          int open = delimiters.pop();
          Token left = tokens.get(open);
          if (open + 1 == i) {
            tight.set(i);
          } else if (left.span().startLine() != token.span().startLine()
              || bodies.contains(new Start(left.span()))) {
            breaks.set(open + 1);
            breaks.set(i);
          } else if (kind == RIGHT_BRACE && tight.get(open + 1)) {
            tight.set(i);
          }
        }
        default -> {}
      }
      previous = kind;
    }
  }

  private int gap(int i) {
    return tokens.get(i).span().startLine() - tokens.get(i - 1).span().endLine();
  }

  private void section(int i) {
    // Keep documentation directly above its declaration, and trailing comments on their line.
    while (i > 1 && tokens.get(i - 1).kind() == COMMENT && gap(i - 1) > 0 && gap(i) <= 1) {
      i--;
    }
    breaks.set(i);
    blank.set(i);
  }

  private String render(String newline) {
    var out = new StringBuilder();
    for (int i = 0; i < tokens.size(); i++) {
      Token token = tokens.get(i);
      if (breaks.get(i)) {
        out.append(newline);
        if (blank.get(i)) {
          out.append(newline);
        }
        out.repeat("  ", Math.min(indentation[i], MAX_INDENT));
      } else if (i > 0 && space(tokens.get(i - 1).kind(), token.kind(), tight.get(i))) {
        out.append(' ');
      }
      out.append(token.value());
    }
    return out.append(newline).toString();
  }

  private static boolean space(TokenKind left, TokenKind right, boolean tight) {
    if (left == COMMENT || right == COMMENT) {
      return true;
    }
    boolean joined =
        switch (left) {
          case DOT,
              LEFT_PAREN,
              LEFT_BRACKET,
              BANG,
              STRING_START,
              STRING_TEXT,
              INTERPOLATION_START,
              INTERPOLATION_END ->
              true;
          default -> tight;
        };
    return !joined
        && switch (right) {
          case RIGHT_PAREN, RIGHT_BRACKET, DOT, COLON, COMMA, QUESTION, INTERPOLATION_END -> false;
          case LEFT_PAREN -> !left.endsOperand() && left != FN;
          case LEFT_BRACKET -> left != TYPE_IDENT && left != IDENT;
          default -> true;
        };
  }
}
