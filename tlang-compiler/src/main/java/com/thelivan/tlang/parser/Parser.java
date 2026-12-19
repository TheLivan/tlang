package com.thelivan.tlang.parser;

import com.thelivan.tlang.ast.Binary;
import com.thelivan.tlang.ast.BinaryOp;
import com.thelivan.tlang.ast.ErrorExpression;
import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.Literal;
import com.thelivan.tlang.ast.Paren;
import com.thelivan.tlang.ast.Unary;
import com.thelivan.tlang.ast.UnaryOp;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Lexer;
import com.thelivan.tlang.lexer.Token;
import com.thelivan.tlang.lexer.TokenKind;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Parses one arithmetic expression, including the end of input. */
public final class Parser {
  public record Result(Expression expression, List<Diagnostic> diagnostics) {
    public Result {
      Objects.requireNonNull(expression);
      diagnostics = List.copyOf(diagnostics);
    }
  }

  // Keep unfinished expressions on the heap, including nested groups and unary chains.
  private sealed interface Pending {
    record Group(Span open) implements Pending {}
    record Negation(Span minus) implements Pending {}
    record Infix(Expression left, BinaryOp op) implements Pending {}
  }

  private final ArrayDeque<Pending> pending = new ArrayDeque<>();
  private final String file;
  private final DiagnosticBag diagnostics = new DiagnosticBag();
  private final Lexer lexer;
  private Token current;
  private int parenDepth;

  private Parser(String file, String source) {
    this.file = file;
    lexer = new Lexer(file, source, diagnostics);
    current = lexer.next();
  }

  public static Result parse(String source) {
    return parse("<input>", source);
  }

  public static Result parse(String file, String source) {
    return new Parser(file, source).parseInput();
  }

  private Result parseInput() {
    Expression expression = parseExpression();
    if (current.kind() == TokenKind.NL) {
      advance();
    }
    if (current.kind() != TokenKind.EOF) {
      if (current.kind() != TokenKind.ERROR && !(expression instanceof ErrorExpression)) {
        expected("EOF");
      }
      // Finish lexing even after a syntax error so later lexical errors are retained.
      while (current.kind() != TokenKind.EOF) {
        advance();
      }
    }
    return new Result(expression, diagnostics.diagnostics());
  }

  private Expression parseExpression() {
    Expression left = operand();
    while (true) {
      // A newline before an operator ends the expression outside parentheses.
      boolean lineBreak = parenDepth == 0 && current.span().startLine() > left.span().endLine();
      Optional<BinaryOp> next = lineBreak ? Optional.empty() : binaryOp(current.kind());

      if (pending.peek() instanceof Pending.Negation(var minus)) {
        pending.pop();
        left = new Unary(UnaryOp.NEGATE, left, minus.through(left.span()));
      } else if (pending.peek() instanceof Pending.Infix(var first, var op)
          && (next.isEmpty() || precedence(op) >= precedence(next.get()))) {
        pending.pop();
        left = new Binary(first, op, left, first.span().through(left.span()));
      } else if (next.isPresent()) {
        pending.push(new Pending.Infix(left, next.get()));
        advance();
        left = operand();
      } else if (pending.peek() instanceof Pending.Group(var open)) {
        pending.pop();
        parenDepth--;
        if (current.kind() != TokenKind.RIGHT_PAREN) {
          if (current.kind() != TokenKind.ERROR) {
            expected(")");
          }
          return new ErrorExpression(open.through(left.span()));
        }
        left = new Paren(left, open.through(advance().span()));
      } else {
        return left;
      }
    }
  }

  private Expression operand() {
    while (true) {
      switch (current.kind()) {
        case INT, FLOAT -> { return new Literal(advance()); }
        case MINUS -> pending.push(new Pending.Negation(advance().span()));
        case LEFT_PAREN -> {
          pending.push(new Pending.Group(advance().span()));
          parenDepth++;
        }
        case PLUS -> {
          expected("expression");
          advance();
        }
        case ERROR -> { return new ErrorExpression(advance().span()); }
        default -> {
          expected("expression");
          Span span = current.span();
          boolean closesGroup = parenDepth > 0 && current.kind() == TokenKind.RIGHT_PAREN;
          if (!closesGroup && current.kind() != TokenKind.EOF) {
            advance();
          }
          return new ErrorExpression(span);
        }
      }
    }
  }

  private static int precedence(BinaryOp op) {
    return switch (op) {
      case ADD, SUBTRACT -> 1;
      case MULTIPLY, DIVIDE, REMAINDER -> 2;
    };
  }

  private static Optional<BinaryOp> binaryOp(TokenKind kind) {
    return switch (kind) {
      case PLUS -> Optional.of(BinaryOp.ADD);
      case MINUS -> Optional.of(BinaryOp.SUBTRACT);
      case STAR -> Optional.of(BinaryOp.MULTIPLY);
      case SLASH -> Optional.of(BinaryOp.DIVIDE);
      case PERCENT -> Optional.of(BinaryOp.REMAINDER);
      default -> Optional.empty();
    };
  }

  private Token advance() {
    Token previous = current;
    current = lexer.next();
    return previous;
  }

  private void expected(String expected) {
    String found = current.kind() == TokenKind.EOF ? "EOF" : current.value();
    diagnostics.add(new Diagnostic(ErrorCode.E004_SYNTAX_ERROR, Severity.ERROR, file, current.span(),
        "Expected " + expected + ", found " + found, expected, found, List.of(), List.of()));
  }
}
