package com.thelivan.tlang.parser;

import com.thelivan.tlang.ast.Assertion;
import com.thelivan.tlang.ast.Assign;
import com.thelivan.tlang.ast.Binary;
import com.thelivan.tlang.ast.BinaryOp;
import com.thelivan.tlang.ast.Binding;
import com.thelivan.tlang.ast.Block;
import com.thelivan.tlang.ast.Call;
import com.thelivan.tlang.ast.Conditional;
import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.ErrorExpression;
import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.FieldInit;
import com.thelivan.tlang.ast.ForLoop;
import com.thelivan.tlang.ast.ImportDecl;
import com.thelivan.tlang.ast.InterpolatedString;
import com.thelivan.tlang.ast.Lambda;
import com.thelivan.tlang.ast.ListLiteral;
import com.thelivan.tlang.ast.Literal;
import com.thelivan.tlang.ast.MapLiteral;
import com.thelivan.tlang.ast.Match;
import com.thelivan.tlang.ast.Member;
import com.thelivan.tlang.ast.Name;
import com.thelivan.tlang.ast.Parameter;
import com.thelivan.tlang.ast.Paren;
import com.thelivan.tlang.ast.Pipe;
import com.thelivan.tlang.ast.Propagate;
import com.thelivan.tlang.ast.RecordLiteral;
import com.thelivan.tlang.ast.Return;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.ast.TestDecl;
import com.thelivan.tlang.ast.TypeRef;
import com.thelivan.tlang.ast.Unary;
import com.thelivan.tlang.ast.UnaryOp;
import com.thelivan.tlang.ast.Update;
import com.thelivan.tlang.ast.Variant;
import com.thelivan.tlang.ast.WhileLoop;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Lexer;
import com.thelivan.tlang.lexer.Token;
import com.thelivan.tlang.lexer.TokenKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Parses one expression, one declaration, or one source module. */
public final class Parser {
  public record Result(Expression expression, List<Diagnostic> diagnostics) {
    public Result {
      Objects.requireNonNull(expression);
      diagnostics = List.copyOf(diagnostics);
    }
  }

  // Each frame suspends an expression until its operand or next item is complete.
  private sealed interface Pending {
    record Group(Span open) implements Pending {}

    record Prefix(UnaryOp op, Span operator) implements Pending {}

    record Infix(Expression left, BinaryOp op) implements Pending {}

    record Arguments(Expression callee, Optional<Expression> input, List<Expression> items)
        implements Pending {}

    record Elements(Span open, List<Expression> items) implements Pending {}

    record Keys(Span open, List<MapLiteral.Entry> entries) implements Pending {}

    record Value(Keys map, Expression key) implements Pending {}

    record Field(Expression target, boolean update, List<FieldInit> fields, Token name)
        implements Pending {}

    record Embedded(Span quote, List<InterpolatedString.Part> parts, Span opening)
        implements Pending {}
  }

  // Deepest nesting of blocks, if/match expressions and type arguments before parsing gives up.
  private static final int MAX_DEPTH = 200;

  // Parser state that a nested block, if or match must not share with the expression around it.
  private record Saved(ArrayDeque<Pending> pending, boolean header) {}

  private ArrayDeque<Pending> pending = new ArrayDeque<>();
  private final String file;
  private final DiagnosticBag diagnostics;
  private final Lexer lexer;
  private Token current;
  private Token previous;
  // True while parsing an `if` condition or `match` subject, where `Type {` opens the body.
  private boolean header;
  private int depth;
  private boolean aborted;
  // Counts consumed tokens and reported errors so recovery can tell progress from a stall.
  private int consumed;
  private int reported;

  private Parser(String file, String source, DiagnosticBag diagnostics) {
    this.file = file;
    this.diagnostics = diagnostics;
    lexer = new Lexer(file, source, diagnostics);
    current = lexer.next();
  }

  public static Result parse(String source) {
    return parse("<input>", source);
  }

  public static Result parse(String file, String source) {
    var diagnostics = new DiagnosticBag();
    return new Parser(file, source, diagnostics).parseInput();
  }

  /** Parses a whole source file; syntax errors (E004) are added to {@code diagnostics}. */
  public static SourceModule parseModule(String file, String source, DiagnosticBag diagnostics) {
    Objects.requireNonNull(file);
    Objects.requireNonNull(source);
    Objects.requireNonNull(diagnostics);
    return new Parser(file, source, diagnostics).parseFile();
  }

  /**
   * Parses one standalone top-level declaration; syntax errors (E004) are added to {@code
   * diagnostics}.
   */
  public static Optional<Declaration> parseDeclaration(
      String file, String source, DiagnosticBag diagnostics) {
    Objects.requireNonNull(file);
    Objects.requireNonNull(source);
    Objects.requireNonNull(diagnostics);
    int diagnosticsBefore = diagnostics.diagnostics().size();
    return new Parser(file, source, diagnostics).parseSingleDeclaration(diagnosticsBefore);
  }

  private Result parseInput() {
    skipLineBreaks();
    Expression expression = parseExpression();
    skipLineBreaks();
    if (current.kind() != TokenKind.EOF
        && current.kind() != TokenKind.ERROR
        && !(expression instanceof ErrorExpression)) {
      expected("EOF");
    }
    // Finish lexing so lexical diagnostics after trailing junk are retained.
    while (current.kind() != TokenKind.EOF) {
      advance();
    }
    return new Result(expression, diagnostics.diagnostics());
  }

  private Expression parseExpression() {
    Expression left = operand();
    while (true) {
      if (!(left instanceof Pipe)) {
        switch (current.kind()) {
          case DOT -> {
            advance();
            if (current.kind() != TokenKind.IDENT) {
              return missing("field name");
            }
            left = member(left);
            continue;
          }
          case QUESTION -> {
            left = new Propagate(left, left.span().through(advance().span()));
            continue;
          }
          case LEFT_PAREN -> {
            left = arguments(left, Optional.empty());
            continue;
          }
          case WITH -> {
            advance();
            if (current.kind() != TokenKind.LEFT_BRACE) {
              return missing("{");
            }
            left = fields(left, true, new ArrayList<>());
            continue;
          }
          case LEFT_BRACE -> {
            if (isTypePath(left) && !(header && !insideBrackets())) {
              left = fields(left, false, new ArrayList<>());
              continue;
            }
          }
          default -> {}
        }
      }

      Optional<BinaryOp> next = left instanceof Pipe ? Optional.empty() : binaryOp(current.kind());
      if (pending.peek() instanceof Pending.Prefix(var op, var operator)) {
        pending.pop();
        left = new Unary(op, left, operator.through(left.span()));
      } else if (pending.peek() instanceof Pending.Infix(var first, var op)
          && (next.isEmpty() || precedence(op) >= precedence(next.get()))) {
        pending.pop();
        if (next.isPresent() && precedence(op) == precedence(next.get()) && nonAssociative(op)) {
          reportChain(first, op);
        }
        left = new Binary(first, op, left, first.span().through(left.span()));
      } else if (next.isPresent()) {
        pending.push(new Pending.Infix(left, next.get()));
        advance();
        left = operand();
      } else if (current.kind() == TokenKind.PIPE) {
        advance();
        if (!startsPath()) {
          return missing("function path");
        }
        Expression callee = path();
        if (current.kind() != TokenKind.LEFT_PAREN) {
          return missing("(");
        }
        left = arguments(callee, Optional.of(left));
      } else if (pending.isEmpty()) {
        return left;
      } else {
        left = finishItem(pending.pop(), left);
        if (left instanceof ErrorExpression) {
          return left;
        }
      }
    }
  }

  private Expression operand() {
    while (true) {
      switch (current.kind()) {
        case INT, FLOAT, BOOL, STRING -> {
          return new Literal(advance());
        }
        case IDENT, TYPE_IDENT -> {
          return path();
        }
        case IO -> {
          Token start = advance();
          if (current.kind() == TokenKind.FN) {
            return lambda(true, start.span());
          }
          return pathFrom(start);
        }
        case FN -> {
          return lambda(false, current.span());
        }
        case STRING_START -> {
          Span quote = advance().span();
          var parts = new ArrayList<InterpolatedString.Part>();
          readText(parts);
          pending.push(new Pending.Embedded(quote, parts, advance().span()));
        }
        case LEFT_BRACKET -> {
          Span open = advance().span();
          if (current.kind() == TokenKind.RIGHT_BRACKET) {
            return new ListLiteral(List.of(), open.through(advance().span()));
          }
          pending.push(new Pending.Elements(open, new ArrayList<>()));
        }
        case MAP_OPEN -> {
          Span open = advance().span();
          if (current.kind() == TokenKind.RIGHT_BRACE) {
            return new MapLiteral(List.of(), open.through(advance().span()));
          }
          pending.push(new Pending.Keys(open, new ArrayList<>()));
        }
        case MINUS -> pending.push(new Pending.Prefix(UnaryOp.NEGATE, advance().span()));
        case BANG -> pending.push(new Pending.Prefix(UnaryOp.NOT, advance().span()));
        case LEFT_PAREN -> pending.push(new Pending.Group(advance().span()));
        case LEFT_BRACE -> {
          return block();
        }
        case IF -> {
          return conditional();
        }
        case MATCH -> {
          return matchExpression();
        }
        case PLUS -> {
          expected("expression");
          advance();
        }
        case ERROR -> {
          reported++;
          return new ErrorExpression(advance().span());
        }
        default -> {
          ErrorExpression error = missing("expression");
          // Leave delimiters for the enclosing construct. Consume other invalid operands
          // so an operator in operand position cannot also start a second infix expression.
          switch (current.kind()) {
            case RIGHT_PAREN,
                RIGHT_BRACE,
                RIGHT_BRACKET,
                INTERPOLATION_END,
                COMMA,
                COLON,
                NL,
                EOF -> {}
            default -> advance();
          }
          return error;
        }
      }
    }
  }

  private boolean startsPath() {
    return current.kind() == TokenKind.IDENT
        || current.kind() == TokenKind.TYPE_IDENT
        || current.kind() == TokenKind.IO;
  }

  private Expression path() {
    return pathFrom(advance());
  }

  private Expression pathFrom(Token start) {
    // The effect keyword also names the standard io module in qualified calls.
    if (start.kind() == TokenKind.IO && current.kind() != TokenKind.DOT) {
      return missing(".");
    }
    Expression result = new Name(start);
    while (current.kind() == TokenKind.DOT) {
      advance();
      if (current.kind() != TokenKind.IDENT && current.kind() != TokenKind.TYPE_IDENT) {
        return missing("name");
      }
      result = member(result);
    }
    return result;
  }

  private Member member(Expression target) {
    Token name = advance();
    return new Member(target, name, target.span().through(name.span()));
  }

  // A type path has an optional lowercase module prefix followed by uppercase names.
  private static boolean isTypePath(Expression node) {
    boolean inModule = false;
    boolean sawType = false;
    while (node instanceof Member member) {
      if (member.name().kind() == TokenKind.TYPE_IDENT) {
        if (inModule) {
          return false;
        }
        sawType = true;
      } else {
        if (!sawType) {
          return false;
        }
        inModule = true;
      }
      node = member.target();
    }
    return node instanceof Name n
        && (n.identifier().kind() == TokenKind.TYPE_IDENT ? !inModule : sawType);
  }

  private Expression arguments(Expression callee, Optional<Expression> input) {
    advance();
    var args = new Pending.Arguments(callee, input, new ArrayList<>());
    if (current.kind() == TokenKind.RIGHT_PAREN) {
      return closeCall(args);
    }
    pending.push(args);
    return operand();
  }

  private Expression closeCall(Pending.Arguments args) {
    if (current.kind() != TokenKind.RIGHT_PAREN) {
      return missing(")");
    }
    var call =
        new Call(args.callee(), args.items(), args.callee().span().through(advance().span()));
    if (args.input().isEmpty()) {
      return call;
    }
    Expression input = args.input().get();
    return new Pipe(input, call, input.span().through(call.span()));
  }

  private Expression fields(Expression target, boolean update, List<FieldInit> fields) {
    advance();
    if (current.kind() == TokenKind.RIGHT_BRACE) {
      return closeFields(target, update, fields);
    }
    if (current.kind() != TokenKind.IDENT) {
      return missing("field name");
    }
    Token name = advance();
    if (current.kind() != TokenKind.COLON) {
      return missing(":");
    }
    advance();
    pending.push(new Pending.Field(target, update, fields, name));
    return operand();
  }

  private Expression closeFields(Expression target, boolean update, List<FieldInit> fields) {
    if (current.kind() != TokenKind.RIGHT_BRACE) {
      return missing("}");
    }
    Span span = target.span().through(advance().span());
    return update ? new Update(target, fields, span) : new RecordLiteral(target, fields, span);
  }

  private Expression finishItem(Pending frame, Expression item) {
    return switch (frame) {
      case Pending.Group(var open) ->
          current.kind() == TokenKind.RIGHT_PAREN
              ? new Paren(item, open.through(advance().span()))
              : missing(")");
      case Pending.Arguments args -> {
        args.items().add(item);
        yield moreItems(TokenKind.RIGHT_PAREN) ? resume(args) : closeCall(args);
      }
      case Pending.Elements elements -> {
        elements.items().add(item);
        if (moreItems(TokenKind.RIGHT_BRACKET)) {
          yield resume(elements);
        }
        yield current.kind() == TokenKind.RIGHT_BRACKET
            ? new ListLiteral(elements.items(), elements.open().through(advance().span()))
            : missing("]");
      }
      case Pending.Keys map -> {
        if (current.kind() != TokenKind.COLON) {
          yield missing(":");
        }
        advance();
        yield resume(new Pending.Value(map, item));
      }
      case Pending.Value(var map, var key) -> {
        map.entries().add(new MapLiteral.Entry(key, item));
        if (moreItems(TokenKind.RIGHT_BRACE)) {
          yield resume(map);
        }
        yield current.kind() == TokenKind.RIGHT_BRACE
            ? new MapLiteral(map.entries(), map.open().through(advance().span()))
            : missing("}");
      }
      case Pending.Field(var target, var update, var fields, var name) -> {
        fields.add(new FieldInit(name, item));
        yield current.kind() == TokenKind.COMMA || current.kind() == TokenKind.NL
            ? fields(target, update, fields)
            : closeFields(target, update, fields);
      }
      case Pending.Embedded(var quote, var parts, var opening) -> {
        if (item instanceof ErrorExpression && current.kind() == TokenKind.EOF) {
          yield item;
        }
        if (current.kind() != TokenKind.INTERPOLATION_END) {
          yield missing("}");
        }
        parts.add(new InterpolatedString.Embedded(item, opening.through(advance().span())));
        readText(parts);
        if (current.kind() == TokenKind.INTERPOLATION_START) {
          yield resume(new Pending.Embedded(quote, parts, advance().span()));
        }
        yield current.kind() == TokenKind.STRING_END
            ? new InterpolatedString(parts, quote.through(advance().span()))
            : missing("\"");
      }
      case Pending.Prefix ignored -> throw new IllegalStateException("Unreduced prefix");
      case Pending.Infix ignored -> throw new IllegalStateException("Unreduced infix");
    };
  }

  private Expression resume(Pending frame) {
    pending.push(frame);
    return operand();
  }

  private boolean moreItems(TokenKind closing) {
    if (current.kind() == TokenKind.COMMA
        || closing == TokenKind.RIGHT_BRACE && current.kind() == TokenKind.NL) {
      advance();
      return current.kind() != closing;
    }
    return false;
  }

  private void readText(List<InterpolatedString.Part> parts) {
    if (current.kind() == TokenKind.STRING_TEXT) {
      parts.add(new InterpolatedString.Text(advance()));
    }
  }

  private ErrorExpression missing(String what) {
    expect(what);
    return new ErrorExpression(current.span());
  }

  // The lexer has already reported an ERROR token, so only count it.
  private void expect(String what) {
    if (current.kind() != TokenKind.ERROR) {
      expected(what);
    } else {
      reported++;
    }
  }

  // Higher binds tighter; the order follows SPEC §3.1 levels 3-8.
  private static int precedence(BinaryOp op) {
    return switch (op) {
      case OR -> 1;
      case AND -> 2;
      case EQUAL, NOT_EQUAL -> 3;
      case LESS, LESS_EQUAL, GREATER, GREATER_EQUAL -> 4;
      case ADD, SUBTRACT -> 5;
      case MULTIPLY, DIVIDE, REMAINDER -> 6;
    };
  }

  private static boolean nonAssociative(BinaryOp op) {
    return switch (op) {
      case EQUAL, NOT_EQUAL, LESS, LESS_EQUAL, GREATER, GREATER_EQUAL -> true;
      case OR, AND, ADD, SUBTRACT, MULTIPLY, DIVIDE, REMAINDER -> false;
    };
  }

  private static Optional<BinaryOp> binaryOp(TokenKind kind) {
    return switch (kind) {
      case PLUS -> Optional.of(BinaryOp.ADD);
      case MINUS -> Optional.of(BinaryOp.SUBTRACT);
      case STAR -> Optional.of(BinaryOp.MULTIPLY);
      case SLASH -> Optional.of(BinaryOp.DIVIDE);
      case PERCENT -> Optional.of(BinaryOp.REMAINDER);
      case LESS -> Optional.of(BinaryOp.LESS);
      case LESS_EQUAL -> Optional.of(BinaryOp.LESS_EQUAL);
      case GREATER -> Optional.of(BinaryOp.GREATER);
      case GREATER_EQUAL -> Optional.of(BinaryOp.GREATER_EQUAL);
      case EQUAL_EQUAL -> Optional.of(BinaryOp.EQUAL);
      case BANG_EQUAL -> Optional.of(BinaryOp.NOT_EQUAL);
      case AND_AND -> Optional.of(BinaryOp.AND);
      case OR_OR -> Optional.of(BinaryOp.OR);
      default -> Optional.empty();
    };
  }

  private void skipLineBreaks() {
    while (current.kind() == TokenKind.NL) {
      advance();
    }
  }

  /** Reports the second operator of a chain; parsing continues as if the chain were left-nested. */
  private void reportChain(Expression first, BinaryOp op) {
    if (first instanceof Binary binary && precedence(binary.operation()) == precedence(op)) {
      return;
    }
    reported++;
    boolean equality = op == BinaryOp.EQUAL || op == BinaryOp.NOT_EQUAL;
    String expected = equality ? "end of equality" : "end of comparison";
    String message =
        (equality ? "Equality" : "Comparison") + " operators cannot be chained without parentheses";
    diagnostics.add(
        new Diagnostic(
            ErrorCode.E004_SYNTAX_ERROR,
            Severity.ERROR,
            file,
            current.span(),
            message,
            expected,
            current.value(),
            List.of(),
            List.of()));
  }

  private Token advance() {
    previous = current;
    current = lexer.next();
    consumed++;
    return previous;
  }

  private void expected(String expected) {
    reported++;
    if (aborted) {
      return;
    }
    String found = found();
    diagnostics.add(
        new Diagnostic(
            ErrorCode.E004_SYNTAX_ERROR,
            Severity.ERROR,
            file,
            current.span(),
            "Expected " + expected + ", found " + found,
            expected,
            found,
            List.of(),
            List.of()));
  }

  private String found() {
    return switch (current.kind()) {
      case EOF -> "EOF";
      case NL -> "NL";
      default -> current.value();
    };
  }

  // Gives up on the whole file: one diagnostic, then every open construct unwinds at EOF.
  private void abort() {
    if (!aborted) {
      reported++;
      diagnostics.add(
          new Diagnostic(
              ErrorCode.E004_SYNTAX_ERROR,
              Severity.ERROR,
              file,
              current.span(),
              "Nesting is deeper than " + MAX_DEPTH + " levels",
              "shallower nesting",
              found(),
              List.of(),
              List.of()));
      aborted = true;
    }
    while (current.kind() != TokenKind.EOF) {
      advance();
    }
  }

  // Runs a nested construct with its own expression stack; the outer one resumes afterwards.
  private <T> T nested(Supplier<T> body, Supplier<T> onAbort) {
    if (depth >= MAX_DEPTH) {
      abort();
      return onAbort.get();
    }
    var savedPending = pending;
    boolean savedHeader = header;
    pending = new ArrayDeque<>();
    header = false;
    depth++;
    try {
      return body.get();
    } finally {
      depth--;
      pending = savedPending;
      header = savedHeader;
    }
  }

  private boolean insideBrackets() {
    for (Pending frame : pending) {
      if (!(frame instanceof Pending.Prefix) && !(frame instanceof Pending.Infix)) {
        return true;
      }
    }
    return false;
  }

  // ---- Module syntax: file = "module" path { import } { declaration | test } ----

  private SourceModule parseFile() {
    var imports = new ArrayList<ImportDecl>();
    var declarations = new ArrayList<Declaration>();
    var tests = new ArrayList<TestDecl>();
    skipLineBreaks();
    int errors = reported;
    Token module = new Token(TokenKind.IDENT, "", current.span());
    if (current.kind() == TokenKind.MODULE) {
      advance();
      module = modulePath().orElse(new Token(TokenKind.IDENT, "", current.span()));
      endOfDeclaration(errors);
    } else {
      expect("module");
    }
    boolean importing = true;
    while (true) {
      skipLineBreaks();
      if (current.kind() == TokenKind.EOF) {
        break;
      }
      int before = consumed;
      errors = reported;
      if (importing && current.kind() == TokenKind.IMPORT) {
        advance();
        importDecl().ifPresent(imports::add);
      } else {
        importing = false;
        declaration(true, tests).ifPresent(declarations::add);
      }
      endOfDeclaration(errors);
      if (consumed == before && current.kind() != TokenKind.EOF) {
        advance();
      }
    }
    return new SourceModule(module.value(), module.span(), imports, declarations, tests);
  }

  private Optional<ImportDecl> importDecl() {
    if (!startsModulePart()) {
      expect("module path");
      return Optional.empty();
    }
    Token first = advance();
    var path = new StringBuilder(first.value());
    Span span = first.span();
    while (current.kind() == TokenKind.DOT) {
      advance();
      if (current.kind() == TokenKind.LEFT_BRACE) {
        Token module = new Token(TokenKind.IDENT, path.toString(), span);
        advance();
        var names = new ArrayList<Token>();
        while (current.kind() == TokenKind.IDENT || current.kind() == TokenKind.TYPE_IDENT) {
          names.add(advance());
          if (current.kind() != TokenKind.COMMA) {
            break;
          }
          advance();
          if (current.kind() == TokenKind.RIGHT_BRACE) {
            break;
          }
        }
        if (names.isEmpty()) {
          expect("name");
          return Optional.empty();
        }
        if (current.kind() != TokenKind.RIGHT_BRACE) {
          expect("}");
          return Optional.empty();
        }
        Span full = span.through(advance().span());
        return Optional.of(new ImportDecl(module, names, full));
      }
      if (!startsModulePart()) {
        expect("name");
        return Optional.empty();
      }
      Token part = advance();
      path.append('.').append(part.value());
      span = span.through(part.span());
    }
    Token module = new Token(TokenKind.IDENT, path.toString(), span);
    return Optional.of(new ImportDecl(module, List.of(), span));
  }

  private void endOfDeclaration(int errorsBefore) {
    if (reported != errorsBefore) {
      syncDeclaration();
    } else if (current.kind() != TokenKind.NL && current.kind() != TokenKind.EOF) {
      expect("NL");
      syncDeclaration();
    }
  }

  // Skips to the next line that starts a declaration.
  private void syncDeclaration() {
    while (current.kind() != TokenKind.EOF) {
      if (previous != null && previous.kind() == TokenKind.NL && startsDeclaration()) {
        return;
      }
      advance();
    }
  }

  private boolean startsDeclaration() {
    return switch (current.kind()) {
      case PUB, RECORD, ENUM, FN, TEST -> true;
      case LET, IO -> current.span().startCol() == 1;
      default -> false;
    };
  }

  private Optional<Token> modulePath() {
    if (!startsModulePart()) {
      expect("module path");
      return Optional.empty();
    }
    Token first = advance();
    var path = new StringBuilder(first.value());
    Span span = first.span();
    while (current.kind() == TokenKind.DOT) {
      advance();
      if (!startsModulePart()) {
        expect("name");
        return Optional.empty();
      }
      Token part = advance();
      path.append('.').append(part.value());
      span = span.through(part.span());
    }
    return Optional.of(new Token(TokenKind.IDENT, path.toString(), span));
  }

  // `io` is a keyword but also names the standard io module.
  private boolean startsModulePart() {
    return current.kind() == TokenKind.IDENT || current.kind() == TokenKind.IO;
  }

  private Optional<Declaration> parseSingleDeclaration(int diagnosticsBefore) {
    skipLineBreaks();
    Optional<Declaration> parsed = declaration(false, List.of());
    if (parsed.isPresent() && reported == 0) {
      skipLineBreaks();
      if (current.kind() != TokenKind.EOF) {
        expect("EOF");
      }
    }
    // Finish lexing so lexical diagnostics after rejected or trailing tokens are retained.
    while (current.kind() != TokenKind.EOF) {
      advance();
    }
    if (reported > 0 || diagnostics.diagnostics().size() > diagnosticsBefore) {
      return Optional.empty();
    }
    return parsed;
  }

  private Optional<Declaration> declaration(boolean allowTests, List<TestDecl> tests) {
    Span start = current.span();
    boolean exported = current.kind() == TokenKind.PUB;
    if (exported) {
      advance();
    }
    boolean io = current.kind() == TokenKind.IO;
    if (io) {
      advance();
    }
    if (allowTests && !exported && current.kind() == TokenKind.TEST) {
      testDecl(io, start).ifPresent(tests::add);
      return Optional.empty();
    }
    if (current.kind() == TokenKind.FN) {
      return function(exported, io, start);
    }
    if (io) {
      expect(!allowTests || exported ? "fn" : "fn or test");
      return Optional.empty();
    }
    return switch (current.kind()) {
      case RECORD -> record(exported, start);
      case ENUM -> enumeration(exported, start);
      case LET -> constant(exported, start);
      default -> {
        expect("declaration");
        yield Optional.empty();
      }
    };
  }

  private Optional<TestDecl> testDecl(boolean io, Span start) {
    advance();
    if (current.kind() == TokenKind.STRING_START) {
      expect("string literal without interpolation");
      return Optional.empty();
    }
    if (current.kind() != TokenKind.STRING) {
      expect("test name");
      return Optional.empty();
    }
    Token name = advance();
    if (current.kind() != TokenKind.LEFT_BRACE) {
      expect("{");
      return Optional.empty();
    }
    Block body = block();
    return Optional.of(new TestDecl(io, name, body, start.through(body.span())));
  }

  private Optional<Declaration> record(boolean exported, Span start) {
    advance();
    Optional<Token> name = typeName();
    if (name.isEmpty()) {
      return Optional.empty();
    }
    List<Token> typeParams = typeParams();
    if (!openBrace()) {
      return Optional.empty();
    }
    List<Parameter> fields = fieldList(TokenKind.RIGHT_BRACE);
    Span span = start.through(previous.span());
    return Optional.of(new Declaration.Struct(exported, name.get(), typeParams, fields, span));
  }

  private Optional<Declaration> enumeration(boolean exported, Span start) {
    advance();
    Optional<Token> name = typeName();
    if (name.isEmpty()) {
      return Optional.empty();
    }
    List<Token> typeParams = typeParams();
    if (!openBrace()) {
      return Optional.empty();
    }
    var variants = new ArrayList<Variant>();
    Span end = name.get().span();
    while (true) {
      skipLineBreaks();
      if (current.kind() == TokenKind.RIGHT_BRACE) {
        end = advance().span();
        break;
      }
      if (current.kind() == TokenKind.EOF) {
        expect("}");
        end = current.span();
        break;
      }
      int before = consumed;
      int errors = reported;
      variants.add(variant());
      endOfItem(errors, TokenKind.RIGHT_BRACE);
      if (consumed == before && current.kind() != TokenKind.EOF) {
        advance();
      }
    }
    return Optional.of(
        new Declaration.Sum(exported, name.get(), typeParams, variants, start.through(end)));
  }

  private Optional<Declaration> constant(boolean exported, Span start) {
    advance();
    if (current.kind() != TokenKind.IDENT && current.kind() != TokenKind.TYPE_IDENT) {
      expect("constant name");
      return Optional.empty();
    }
    Token name = advance();
    if (current.kind() != TokenKind.COLON) {
      expect(":");
      return Optional.empty();
    }
    advance();
    TypeRef type = typeRef();
    if (current.kind() != TokenKind.EQUAL) {
      expect("=");
      return Optional.empty();
    }
    advance();
    Expression value = parseExpression();
    return Optional.of(
        new Declaration.Const(exported, name, type, value, start.through(value.span())));
  }

  private Variant variant() {
    if (current.kind() != TokenKind.TYPE_IDENT) {
      expect("variant name");
      return new Variant(errorToken(), List.of());
    }
    Token name = advance();
    if (current.kind() == TokenKind.LEFT_PAREN) {
      advance();
      return new Variant(name, fieldList(TokenKind.RIGHT_PAREN));
    }
    if (current.kind() == TokenKind.LEFT_BRACE) {
      advance();
      return new Variant(name, fieldList(TokenKind.RIGHT_BRACE));
    }
    return new Variant(name, List.of());
  }

  private Optional<Declaration> function(boolean exported, boolean io, Span start) {
    Token keyword = advance();
    if (current.kind() != TokenKind.IDENT) {
      expect("function name");
      return Optional.empty();
    }
    Token name = advance();
    List<Token> typeParams = typeParams();
    if (current.kind() != TokenKind.LEFT_PAREN) {
      expect("(");
      return Optional.empty();
    }
    advance();
    List<Parameter> parameters = fieldList(TokenKind.RIGHT_PAREN);
    TypeRef result;
    if (current.kind() == TokenKind.ARROW) {
      advance();
      result = typeRef();
    } else {
      Span end = previous.span();
      result =
          new TypeRef(
              new Token(
                  TokenKind.TYPE_IDENT,
                  "Unit",
                  new Span(end.endLine(), end.endCol(), end.endLine(), end.endCol())),
              List.of());
    }
    var requires = new ArrayList<Expression>();
    var ensures = new ArrayList<Expression>();
    if (current.kind() == TokenKind.NL) {
      advance();
      if (current.kind() != TokenKind.REQUIRES && current.kind() != TokenKind.ENSURES) {
        expect("requires or ensures");
        return Optional.empty();
      }
    }
    while (current.kind() == TokenKind.REQUIRES || current.kind() == TokenKind.ENSURES) {
      var clauses = advance().kind() == TokenKind.REQUIRES ? requires : ensures;
      clauses.add(parseExpression());
      if (current.kind() != TokenKind.NL) {
        expect("NL");
        return Optional.empty();
      }
      skipLineBreaks();
    }
    if (current.kind() != TokenKind.LEFT_BRACE) {
      expect("{");
      return Optional.empty();
    }
    Block body = block();
    return Optional.of(
        new Declaration.Function(
            exported,
            name,
            keyword,
            io,
            typeParams,
            parameters,
            result,
            requires,
            ensures,
            body,
            start.through(body.span())));
  }

  private Optional<Token> typeName() {
    if (current.kind() == TokenKind.TYPE_IDENT) {
      return Optional.of(advance());
    }
    expect("type name");
    return Optional.empty();
  }

  private boolean openBrace() {
    if (current.kind() != TokenKind.LEFT_BRACE) {
      expect("{");
      return false;
    }
    advance();
    return true;
  }

  // Parses `name: Type` items up to and including the closing delimiter.
  private List<Parameter> fieldList(TokenKind closer) {
    var fields = new ArrayList<Parameter>();
    String closing = closer == TokenKind.RIGHT_PAREN ? ")" : "}";
    while (true) {
      skipLineBreaks();
      if (current.kind() == closer) {
        advance();
        break;
      }
      if (current.kind() == TokenKind.EOF) {
        expect(closing);
        break;
      }
      int before = consumed;
      int errors = reported;
      fields.add(parameter());
      if (reported != errors) {
        skipItem(closer, true);
      }
      if (current.kind() == TokenKind.COMMA) {
        advance();
      } else if (current.kind() != TokenKind.NL
          && current.kind() != closer
          && current.kind() != TokenKind.EOF) {
        expect("," + (closer == TokenKind.RIGHT_BRACE ? " NL" : "") + " or " + closing);
        skipItem(closer, true);
      }
      if (consumed == before && current.kind() != TokenKind.EOF) {
        advance();
      }
    }
    return fields;
  }

  private Parameter parameter() {
    if (current.kind() != TokenKind.IDENT) {
      expect("name");
      return new Parameter(errorToken(), errorType());
    }
    Token name = advance();
    if (current.kind() != TokenKind.COLON) {
      expect(":");
      return new Parameter(name, errorType());
    }
    advance();
    return new Parameter(name, typeRef());
  }

  private TypeRef typeRef() {
    if (current.kind() == TokenKind.IDENT) {
      Token qualifier = advance();
      if (current.kind() != TokenKind.DOT) {
        expect(".");
        return errorType();
      }
      advance();
      if (current.kind() != TokenKind.TYPE_IDENT) {
        expect("type");
        return errorType();
      }
      Token name = advance();
      return typeRefTail(Optional.of(qualifier), name);
    }
    if (current.kind() != TokenKind.TYPE_IDENT) {
      expect("type");
      return errorType();
    }
    Token name = advance();
    if (name.value().equals("Fn") || name.value().equals("IoFn")) {
      return fnTypeRef(name);
    }
    return typeRefTail(Optional.empty(), name);
  }

  private TypeRef fnTypeRef(Token name) {
    if (current.kind() != TokenKind.LEFT_PAREN) {
      expect("(");
      return errorType();
    }
    if (depth >= MAX_DEPTH) {
      abort();
      return errorType();
    }
    depth++;
    try {
      advance();
      var arguments = new ArrayList<TypeRef>();
      while (current.kind() != TokenKind.RIGHT_PAREN && current.kind() != TokenKind.EOF) {
        arguments.add(typeRef());
        if (current.kind() != TokenKind.COMMA) {
          break;
        }
        advance();
      }
      if (current.kind() == TokenKind.RIGHT_PAREN) {
        advance();
      } else {
        expect(")");
        return errorType();
      }
      if (current.kind() != TokenKind.ARROW) {
        expect("->");
        return errorType();
      }
      advance();
      arguments.add(typeRef());
      return new TypeRef(Optional.empty(), name, arguments);
    } finally {
      depth--;
    }
  }

  private List<Token> typeParams() {
    if (current.kind() != TokenKind.LEFT_BRACKET) {
      return List.of();
    }
    advance();
    var params = new ArrayList<Token>();
    while (current.kind() != TokenKind.RIGHT_BRACKET && current.kind() != TokenKind.EOF) {
      if (current.kind() != TokenKind.TYPE_IDENT) {
        expect("type parameter");
        skipItem(TokenKind.RIGHT_BRACKET, true);
      } else {
        params.add(advance());
      }
      if (current.kind() == TokenKind.COMMA) {
        advance();
      } else if (current.kind() != TokenKind.RIGHT_BRACKET && current.kind() != TokenKind.EOF) {
        expect(", or ]");
        skipItem(TokenKind.RIGHT_BRACKET, true);
      }
    }
    if (params.isEmpty()) {
      expect("type parameter");
    }
    if (current.kind() == TokenKind.RIGHT_BRACKET) {
      advance();
    } else {
      expect("]");
    }
    return params;
  }

  private Expression lambda(boolean io, Span start) {
    return nested(() -> lambdaBody(io, start), () -> new ErrorExpression(current.span()));
  }

  private Expression lambdaBody(boolean io, Span start) {
    Token keyword = advance();
    if (current.kind() != TokenKind.LEFT_PAREN) {
      return missing("(");
    }
    advance();
    var params = new ArrayList<Lambda.Param>();
    while (current.kind() != TokenKind.RIGHT_PAREN && current.kind() != TokenKind.EOF) {
      if (current.kind() != TokenKind.IDENT) {
        expect("parameter name");
        skipItem(TokenKind.RIGHT_PAREN, true);
      } else {
        Token name = advance();
        Optional<TypeRef> type = Optional.empty();
        if (current.kind() == TokenKind.COLON) {
          advance();
          type = Optional.of(typeRef());
        }
        params.add(new Lambda.Param(name, type));
      }
      if (current.kind() == TokenKind.COMMA) {
        advance();
      } else if (current.kind() != TokenKind.RIGHT_PAREN && current.kind() != TokenKind.EOF) {
        expect(", or )");
        skipItem(TokenKind.RIGHT_PAREN, true);
      }
    }
    if (current.kind() != TokenKind.RIGHT_PAREN) {
      return missing(")");
    }
    advance();
    Optional<TypeRef> result = Optional.empty();
    if (current.kind() == TokenKind.ARROW) {
      advance();
      result = Optional.of(typeRef());
    }
    if (current.kind() != TokenKind.LEFT_BRACE) {
      return missing("{");
    }
    Block body = block();
    return new Lambda(io, keyword, params, result, body, start.through(body.span()));
  }

  private TypeRef typeRefTail(Optional<Token> qualifier, Token name) {
    if (current.kind() != TokenKind.LEFT_BRACKET) {
      return new TypeRef(qualifier, name, List.of());
    }
    if (depth >= MAX_DEPTH) {
      abort();
      return new TypeRef(qualifier, name, List.of());
    }
    depth++;
    try {
      advance();
      var arguments = new ArrayList<TypeRef>();
      while (true) {
        arguments.add(typeRef());
        if (current.kind() != TokenKind.COMMA) {
          break;
        }
        advance();
        if (current.kind() == TokenKind.RIGHT_BRACKET) {
          break;
        }
      }
      if (current.kind() == TokenKind.RIGHT_BRACKET) {
        advance();
      } else {
        expect("]");
      }
      return new TypeRef(qualifier, name, arguments);
    } finally {
      depth--;
    }
  }

  private Token errorToken() {
    return new Token(TokenKind.ERROR, "", current.span());
  }

  private TypeRef errorType() {
    return new TypeRef(errorToken(), List.of());
  }

  // Item separator inside braces: NL or the closing delimiter; otherwise skip the item's rest.
  private void endOfItem(int errorsBefore, TokenKind closer) {
    if (reported != errorsBefore) {
      skipItem(closer, false);
    } else if (current.kind() != TokenKind.NL
        && current.kind() != closer
        && current.kind() != TokenKind.EOF) {
      expect("NL");
      skipItem(closer, false);
    }
  }

  // Skips the rest of a broken item, leaving its NL (or comma) and the closing delimiter.
  private void skipItem(TokenKind closer, boolean commaEnds) {
    int nesting = 0;
    while (current.kind() != TokenKind.EOF) {
      switch (current.kind()) {
        case LEFT_PAREN, LEFT_BRACKET, LEFT_BRACE, MAP_OPEN -> nesting++;
        case RIGHT_PAREN, RIGHT_BRACKET, RIGHT_BRACE -> {
          if (nesting == 0 && current.kind() == closer) {
            return;
          }
          nesting = Math.max(0, nesting - 1);
        }
        case NL -> {
          if (nesting == 0) {
            return;
          }
        }
        case COMMA -> {
          if (nesting == 0 && commaEnds) {
            return;
          }
        }
        default -> {}
      }
      advance();
    }
  }

  // ---- Blocks, bindings, if and match ----

  private Block block() {
    return nested(this::blockBody, () -> new Block(List.of(), current.span()));
  }

  private Block blockBody() {
    Span open = advance().span();
    var items = new ArrayList<Expression>();
    while (true) {
      skipLineBreaks();
      if (current.kind() == TokenKind.RIGHT_BRACE || current.kind() == TokenKind.EOF) {
        break;
      }
      int before = consumed;
      int errors = reported;
      items.add(statement());
      endOfItem(errors, TokenKind.RIGHT_BRACE);
      if (consumed == before
          && current.kind() != TokenKind.EOF
          && current.kind() != TokenKind.RIGHT_BRACE) {
        advance();
      }
    }
    Span end = current.span();
    if (current.kind() == TokenKind.RIGHT_BRACE) {
      advance();
    } else {
      expect("}");
    }
    return new Block(items, open.through(end));
  }

  private Expression statement() {
    return switch (current.kind()) {
      case LET -> binding(false);
      case VAR -> binding(true);
      case FOR -> forLoop();
      case WHILE -> whileLoop();
      case RETURN -> returnStmt();
      case ASSERT -> assertion();
      default -> {
        Expression item = parseExpression();
        if (item instanceof Name name && current.kind() == TokenKind.EQUAL) {
          advance();
          Expression value = parseExpression();
          yield new Assign(name.identifier(), value, name.span().through(value.span()));
        }
        yield item;
      }
    };
  }

  private Expression binding(boolean mutable) {
    Span keyword = advance().span();
    if (current.kind() != TokenKind.IDENT) {
      return missing("name");
    }
    Token name = advance();
    Optional<TypeRef> annotation = Optional.empty();
    if (current.kind() == TokenKind.COLON) {
      advance();
      annotation = Optional.of(typeRef());
    }
    if (current.kind() != TokenKind.EQUAL) {
      return missing("=");
    }
    advance();
    Expression value = parseExpression();
    return new Binding(name, mutable, annotation, value, keyword.through(value.span()));
  }

  private Expression forLoop() {
    return nested(this::forLoopBody, () -> new ErrorExpression(current.span()));
  }

  private Expression forLoopBody() {
    Span start = advance().span();
    if (current.kind() != TokenKind.IDENT) {
      return missing("name");
    }
    Token variable = advance();
    if (current.kind() != TokenKind.IN) {
      return missing("in");
    }
    advance();
    header = true;
    Expression iterable = parseExpression();
    header = false;
    if (iterable instanceof ErrorExpression) {
      return iterable;
    }
    if (current.kind() != TokenKind.LEFT_BRACE) {
      return missing("{");
    }
    Block body = block();
    return new ForLoop(variable, iterable, body, start.through(body.span()));
  }

  private Expression whileLoop() {
    return nested(this::whileLoopBody, () -> new ErrorExpression(current.span()));
  }

  private Expression whileLoopBody() {
    Span start = advance().span();
    header = true;
    Expression condition = parseExpression();
    header = false;
    if (condition instanceof ErrorExpression) {
      return condition;
    }
    if (current.kind() != TokenKind.LEFT_BRACE) {
      return missing("{");
    }
    Block body = block();
    return new WhileLoop(condition, body, start.through(body.span()));
  }

  private Expression returnStmt() {
    Span start = advance().span();
    if (current.kind() == TokenKind.NL
        || current.kind() == TokenKind.RIGHT_BRACE
        || current.kind() == TokenKind.EOF) {
      return new Return(Optional.empty(), start);
    }
    Expression value = parseExpression();
    return new Return(Optional.of(value), start.through(value.span()));
  }

  private Expression assertion() {
    Span start = advance().span();
    Expression condition = parseExpression();
    if (condition instanceof ErrorExpression) {
      return condition;
    }
    Optional<Expression> message = Optional.empty();
    Span end = condition.span();
    if (current.kind() == TokenKind.COMMA) {
      advance();
      Expression detail = parseExpression();
      if (detail instanceof ErrorExpression) {
        return detail;
      }
      message = Optional.of(detail);
      end = detail.span();
    }
    return new Assertion(condition, message, start.through(end));
  }

  private Expression conditional() {
    return nested(this::conditionalBody, () -> new ErrorExpression(current.span()));
  }

  private record Branch(Span start, Expression condition, Block then) {}

  private Expression conditionalBody() {
    var branches = new ArrayList<Branch>();
    Block otherwise;
    while (true) {
      Span start = advance().span();
      header = true;
      Expression condition = parseExpression();
      header = false;
      if (condition instanceof ErrorExpression) {
        return condition;
      }
      if (current.kind() != TokenKind.LEFT_BRACE) {
        return missing("{");
      }
      Block then = block();
      branches.add(new Branch(start, condition, then));
      if (current.kind() != TokenKind.ELSE) {
        Span end = then.span();
        otherwise =
            new Block(
                List.of(), new Span(end.endLine(), end.endCol(), end.endLine(), end.endCol()));
        break;
      }
      advance();
      if (current.kind() == TokenKind.IF) {
        continue;
      }
      if (current.kind() != TokenKind.LEFT_BRACE) {
        return missing("{ or if");
      }
      otherwise = block();
      break;
    }
    // Fold `else if` chains from the last branch outwards without recursion.
    for (int i = branches.size() - 1; ; i--) {
      Branch branch = branches.get(i);
      var result =
          new Conditional(
              branch.condition(),
              branch.then(),
              otherwise,
              branch.start().through(otherwise.span()));
      if (i == 0) {
        return result;
      }
      otherwise = new Block(List.of(result), result.span());
    }
  }

  private Expression matchExpression() {
    return nested(this::matchBody, () -> new ErrorExpression(current.span()));
  }

  private Expression matchBody() {
    Span start = advance().span();
    header = true;
    Expression subject = parseExpression();
    header = false;
    if (subject instanceof ErrorExpression) {
      return subject;
    }
    if (!openBrace()) {
      return new ErrorExpression(current.span());
    }
    var arms = new ArrayList<Match.Arm>();
    while (true) {
      skipLineBreaks();
      if (current.kind() == TokenKind.RIGHT_BRACE || current.kind() == TokenKind.EOF) {
        break;
      }
      int before = consumed;
      int errors = reported;
      arms.add(arm());
      endOfItem(errors, TokenKind.RIGHT_BRACE);
      if (consumed == before
          && current.kind() != TokenKind.EOF
          && current.kind() != TokenKind.RIGHT_BRACE) {
        advance();
      }
    }
    Span end = current.span();
    if (current.kind() == TokenKind.RIGHT_BRACE) {
      advance();
    } else {
      expect("}");
    }
    return new Match(subject, arms, start.through(end));
  }

  // arm = ( "_" | [ module "." ] Variant [ "(" binding { "," binding } ")" ] ) "->" expr
  private Match.Arm arm() {
    int errors = reported;
    if (current.kind() != TokenKind.IDENT && current.kind() != TokenKind.TYPE_IDENT) {
      expect("pattern");
      return failedArm(errorToken());
    }
    Token first = advance();
    var path = new StringBuilder(first.value());
    Span span = first.span();
    TokenKind kind = first.kind();
    while (current.kind() == TokenKind.DOT) {
      advance();
      if (current.kind() != TokenKind.IDENT && current.kind() != TokenKind.TYPE_IDENT) {
        expect("name");
        return failedArm(new Token(kind, path.toString(), span));
      }
      Token part = advance();
      path.append('.').append(part.value());
      span = span.through(part.span());
      kind = part.kind();
    }
    Token variant = new Token(kind, path.toString(), span);
    var bindings = new ArrayList<Token>();
    if (current.kind() == TokenKind.LEFT_PAREN) {
      advance();
      while (current.kind() != TokenKind.RIGHT_PAREN) {
        if (current.kind() != TokenKind.IDENT) {
          expect("binding");
          break;
        }
        bindings.add(advance());
        if (current.kind() != TokenKind.COMMA) {
          break;
        }
        advance();
      }
      if (current.kind() == TokenKind.RIGHT_PAREN) {
        advance();
      } else if (reported == errors) {
        expect(")");
      }
    }
    Optional<Expression> guard = Optional.empty();
    if (current.kind() == TokenKind.IF) {
      advance();
      guard = Optional.of(parseExpression());
    }
    if (current.kind() != TokenKind.ARROW) {
      if (reported == errors) {
        expect("->");
      }
      return new Match.Arm(variant, bindings, guard, new ErrorExpression(current.span()));
    }
    advance();
    return new Match.Arm(variant, bindings, guard, parseExpression());
  }

  private Match.Arm failedArm(Token variant) {
    return new Match.Arm(variant, List.of(), Optional.empty(), new ErrorExpression(current.span()));
  }
}
