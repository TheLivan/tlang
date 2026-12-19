package com.thelivan.tlang;

import static com.thelivan.tlang.Type.BOOL;
import static com.thelivan.tlang.Type.FLOAT;
import static com.thelivan.tlang.Type.INT;
import static com.thelivan.tlang.Type.STR;
import static com.thelivan.tlang.Type.UNIT;
import static com.thelivan.tlang.Type.UNKNOWN;
import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E101_UNKNOWN_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E102_UNKNOWN_MODULE;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E106_SHADOWED_BINDING;
import static com.thelivan.tlang.diag.ErrorCode.E107_UNUSED_BINDING;
import static com.thelivan.tlang.diag.ErrorCode.E108_UNUSED_IMPORT;
import static com.thelivan.tlang.diag.ErrorCode.E201_TYPE_ANNOTATION_NEEDED;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E203_WRONG_ARITY;
import static com.thelivan.tlang.diag.ErrorCode.E204_NON_EXHAUSTIVE_MATCH;
import static com.thelivan.tlang.diag.ErrorCode.E205_UNREACHABLE_ARM;
import static com.thelivan.tlang.diag.ErrorCode.E206_INVALID_TRY_OPERATOR;
import static com.thelivan.tlang.diag.ErrorCode.E207_UNUSED_VALUE;
import static com.thelivan.tlang.diag.ErrorCode.E209_IMPLICIT_STR_CONCAT;
import static com.thelivan.tlang.diag.ErrorCode.E301_IMPURE_CALL;

import com.thelivan.tlang.ast.Binary;
import com.thelivan.tlang.ast.BinaryOp;
import com.thelivan.tlang.ast.Binding;
import com.thelivan.tlang.ast.Block;
import com.thelivan.tlang.ast.Call;
import com.thelivan.tlang.ast.Conditional;
import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.Declaration.Function;
import com.thelivan.tlang.ast.Declaration.Struct;
import com.thelivan.tlang.ast.Declaration.Sum;
import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.FieldInit;
import com.thelivan.tlang.ast.InterpolatedString;
import com.thelivan.tlang.ast.ListLiteral;
import com.thelivan.tlang.ast.Literal;
import com.thelivan.tlang.ast.Match;
import com.thelivan.tlang.ast.Member;
import com.thelivan.tlang.ast.Name;
import com.thelivan.tlang.ast.Parameter;
import com.thelivan.tlang.ast.Paren;
import com.thelivan.tlang.ast.Propagate;
import com.thelivan.tlang.ast.RecordLiteral;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.ast.Unary;
import com.thelivan.tlang.ast.UnaryOp;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.SuggestedFix;
import com.thelivan.tlang.diag.TextEdit;
import com.thelivan.tlang.lexer.Token;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Checker {
  private final Symbols symbols;
  private final boolean build;
  private final Problems problems;
  private final Map<Expression, Type> types = new IdentityHashMap<>();
  private final Map<String, Type> locals = new LinkedHashMap<>();
  private final Map<String, Token> unused = new LinkedHashMap<>();
  private Function function;
  private final Map<String, Token> imports = new LinkedHashMap<>();
  private final Set<String> usedImports = new HashSet<>();
  private int depth;

  Checker(Symbols symbols, Problems problems, boolean build) {
    this.build = build;
    this.symbols = symbols;
    this.problems = problems;
  }

  Map<Expression, Type> check(SourceModule module) {
    for (Token token : module.imports()) {
      if (!token.value().equals("std.io") && !token.value().equals("std.str")) {
        problems.error(E102_UNKNOWN_MODULE, token.span(), "Unknown module '" + token.value() + "'");
      } else if (imports.putIfAbsent(token.value(), token) != null) {
        problems.error(E104_DUPLICATE_DECLARATION, token.span(), "Duplicate import");
      }
    }
    for (Declaration decl : module.declarations()) {
      if (decl instanceof Function f) {
        function = f;
        locals.clear();
        unused.clear();
        for (Parameter p : f.parameters()) {
          bind(p.name(), Type.from(p.type()));
        }
        check(f.body(), Type.from(f.result()));
        unused.values().forEach(this::unusedBinding);
      }
    }
    for (Token token : imports.values()) {
      if (!usedImports.contains(token.value())) {
        problems.error(E108_UNUSED_IMPORT, token.span(), "Unused import '" + token.value() + "'");
      }
    }
    return types;
  }

  private void bind(Token token, Type type) {
    String name = token.value();
    if (name.equals("_")) {
      return;
    }
    if (locals.putIfAbsent(name, type) != null) {
      problems.error(E106_SHADOWED_BINDING, token.span(), "Binding '" + name + "' already exists");
    } else if (!name.startsWith("_")) {
      unused.put(name, token);
    }
  }

  private void unusedBinding(Token token) {
    problems.error(E107_UNUSED_BINDING, token.span(), "Unused binding '" + token.value() + "'");
  }

  private Type check(Expression expr, Type expected) {
    if (depth >= 256) {
      problems.error(
          E004_SYNTAX_ERROR, expr.span(), "Expression nesting exceeds the checker limit");
      return UNKNOWN;
    }
    depth++;
    Type actual =
        switch (expr) {
          case Block block -> block(block, expected);
          case Binding b -> {
            Type annotation =
                b.annotation().filter(symbols::validate).map(Type::from).orElse(UNKNOWN);
            bind(b.name(), check(b.value(), annotation));
            yield UNIT;
          }
          case Literal literal -> literal(literal);
          case ListLiteral list -> list(list, expected);
          case InterpolatedString string -> {
            for (var part : string.parts()) {
              if (part instanceof InterpolatedString.Embedded embedded) {
                check(embedded.expression(), UNKNOWN);
              }
            }
            yield STR;
          }
          case Name n when n.identifier().value().equals("None") ->
              construct(n, List.of(), expected);
          case Name n -> {
            String name = n.identifier().value();
            unused.remove(name);
            yield locals.containsKey(name)
                ? locals.get(name)
                : problems.unknown(n.identifier(), locals.keySet());
          }
          case Call call -> call(call, expected);
          case Member m
              when m.target() instanceof Name n
                  && symbols.declarations.get(n.identifier().value()) instanceof Sum ->
              construct(m, List.of(), expected);
          case Member m -> {
            Type owner = check(m.target(), UNKNOWN);
            List<Parameter> fields =
                symbols.declarations.get(owner.name()) instanceof Struct s ? s.fields() : List.of();
            yield fields.stream()
                .filter(p -> p.name().value().equals(m.name().value()))
                .map(p -> Type.from(p.type()))
                .findFirst()
                .orElseGet(
                    () ->
                        problems.unknown(
                            m.name(), fields.stream().map(p -> p.name().value()).toList()));
          }
          case RecordLiteral record -> record(record);
          case Propagate p -> propagate(p);
          case Match m -> match(m, expected);
          case Conditional c -> {
            check(c.condition(), BOOL);
            Type thenType = check(c.thenBranch(), expected);
            check(c.elseBranch(), thenType);
            yield thenType;
          }
          case Paren p -> check(p.expression(), expected);
          case Unary u -> {
            Type operand = check(u.expression(), u.operation() == UnaryOp.NOT ? BOOL : UNKNOWN);
            if (u.operation() == UnaryOp.NEGATE && !operand.equals(FLOAT)) {
              problems.mismatch(u.span(), INT, operand);
            }
            yield operand;
          }
          case Binary b -> binary(b);
          default -> {
            problems.error(
                E004_SYNTAX_ERROR, expr.span(), "Unsupported expression in a single-file build");
            yield UNKNOWN;
          }
        };
    depth--;
    types.put(expr, actual);
    if (!(expr instanceof Block
        || expr instanceof Paren
        || expr instanceof Conditional
        || expr instanceof Match)) {
      problems.mismatch(expr.span(), expected, actual);
    }
    return actual;
  }

  private Type block(Block block, Type expected) {
    var outer = new HashSet<>(locals.keySet());
    Type result = UNIT;
    for (int i = 0; i < block.items().size(); i++) {
      Expression item = block.items().get(i);
      boolean last = i == block.items().size() - 1;
      result = check(item, last ? expected : UNKNOWN);
      if (!last && !result.equals(UNIT) && !result.equals(UNKNOWN)) {
        Span s = item.span();
        problems.report(
            E207_UNUSED_VALUE,
            s,
            "Unused value of type " + result,
            "Unit",
            result.toString(),
            List.of(),
            new SuggestedFix(
                "Discard explicitly",
                new TextEdit(
                    new Span(s.startLine(), s.startCol(), s.startLine(), s.startCol()),
                    "let _ = ")));
      }
    }
    if (block.items().isEmpty()) {
      problems.mismatch(block.span(), expected, UNIT);
    }
    leave(outer);
    return result;
  }

  private void leave(Set<String> outer) {
    locals.keySet().removeIf(key -> !outer.contains(key));
    unused
        .values()
        .removeIf(
            token -> {
              if (outer.contains(token.value())) {
                return false;
              }
              unusedBinding(token);
              return true;
            });
  }

  private Type list(ListLiteral list, Type expected) {
    Type element = expected.name().equals("List") ? expected.arguments().getFirst() : UNKNOWN;
    if (list.elements().isEmpty() && element.equals(UNKNOWN)) {
      problems.error(E201_TYPE_ANNOTATION_NEEDED, list.span(), "Provide a type for the empty list");
      return UNKNOWN;
    }
    for (Expression item : list.elements()) {
      Type actual = check(item, element);
      if (element.equals(UNKNOWN)) {
        element = actual;
      }
    }
    return new Type("List", List.of(element));
  }

  private Type literal(Literal literal) {
    return switch (literal.token().kind()) {
      case BOOL -> BOOL;
      case STRING -> STR;
      case FLOAT -> FLOAT;
      case INT -> {
        try {
          Long.parseLong(literal.token().value().replace("_", ""));
        } catch (NumberFormatException e) {
          problems.error(E202_TYPE_MISMATCH, literal.span(), "Literal is outside the Int range");
        }
        yield INT;
      }
      default -> throw new IllegalStateException("Unexpected literal");
    };
  }

  private Type binary(Binary b) {
    Type left = check(b.left(), UNKNOWN);
    if (left.equals(STR) && b.operation() == BinaryOp.ADD) {
      Type right = check(b.right(), UNKNOWN);
      if (!right.equals(UNKNOWN) && !right.equals(STR)) {
        problems.report(
            E209_IMPLICIT_STR_CONCAT,
            b.right().span(),
            "Use interpolation to append " + right + " to Str",
            "Str",
            right.toString(),
            List.of(),
            new SuggestedFix("Use string interpolation", interpolationFix(b)));
      }
      return STR;
    }
    check(b.right(), left);
    return switch (b.operation()) {
      case EQUAL, NOT_EQUAL -> BOOL;
      case AND, OR -> {
        problems.mismatch(b.left().span(), BOOL, left);
        yield BOOL;
      }
      default -> {
        if (!left.equals(FLOAT)) {
          problems.mismatch(b.left().span(), INT, left);
        }
        yield switch (b.operation()) {
          case LESS, LESS_EQUAL, GREATER, GREATER_EQUAL -> BOOL;
          default -> left;
        };
      }
    };
  }

  private TextEdit interpolationFix(Binary b) {
    String right = problems.text(b.right().span());
    String value = "${" + right + "}\"";
    if (b.left() instanceof Literal literal) {
      String prefix = literal.token().value();
      String source = problems.text(b.span());
      if (source.substring(prefix.length(), source.length() - right.length()).strip().equals("+")) {
        return new TextEdit(b.span(), prefix.substring(0, prefix.length() - 1) + value);
      }
    }
    return new TextEdit(b.right().span(), "\"" + value);
  }

  private Type call(Call call, Type expected) {
    String name = Symbols.path(call.callee());
    if (symbols.declarations.get(name) instanceof Function f) {
      if (f.io()) {
        effect(call, name);
      }
      arguments(call, Symbols.types(f.parameters()));
      return Type.from(f.result());
    }
    if (name.equals("todo")) {
      problems.arity(call.span(), 0, call.arguments().size());
      problems
          .bag()
          .add(
              new Diagnostic(
                  build ? ErrorCode.E401_TODO_IN_BUILD : ErrorCode.W401,
                  build ? Severity.ERROR : Severity.WARNING,
                  problems.file(),
                  call.span(),
                  "Replace todo() before building",
                  "",
                  "todo()",
                  List.of(),
                  List.of()));
      return expected;
    }
    if (call.callee() instanceof Member member && member.target() instanceof Name n) {
      String module = "std." + n.identifier().value();
      if (imports.containsKey(module)) {
        usedImports.add(module);
        return standardCall(call, name);
      }
    }
    return construct(call, call.arguments(), expected);
  }

  private Type standardCall(Call call, String name) {
    return switch (name) {
      case "io.println" -> {
        effect(call, name);
        yield signature(call, UNIT, STR);
      }
      case "str.len" -> signature(call, INT, STR);
      case "str.isEmpty" -> signature(call, BOOL, STR);
      case "str.trim" -> signature(call, STR, STR);
      case "str.split" -> signature(call, new Type("List", List.of(STR)), STR, STR);
      case "str.join" -> signature(call, STR, new Type("List", List.of(STR)), STR);
      case "str.startsWith", "str.endsWith", "str.contains" -> signature(call, BOOL, STR, STR);
      case "str.parseInt" -> signature(call, new Type("Result", List.of(INT, STR)), STR);
      case "str.parseFloat" -> signature(call, new Type("Result", List.of(FLOAT, STR)), STR);
      case "str.fromInt" -> signature(call, STR, INT);
      case "str.fromFloat" -> signature(call, STR, FLOAT);
      default -> unknownCall(call.callee(), call.arguments());
    };
  }

  private Type signature(Call call, Type result, Type... params) {
    arguments(call, List.of(params));
    return result;
  }

  private Type unknownCall(Expression target, List<Expression> args) {
    problems.error(
        E101_UNKNOWN_SYMBOL, target.span(), "Unknown callable '" + Symbols.path(target) + "'");
    args.forEach(arg -> check(arg, UNKNOWN));
    return UNKNOWN;
  }

  private void effect(Call call, String name) {
    if (!function.io()) {
      problems.report(
          E301_IMPURE_CALL,
          call.span(),
          "Pure function '" + function.name().value() + "' cannot call io function '" + name + "'",
          "pure fn",
          "io fn",
          List.of(),
          new SuggestedFix(
              "Mark '" + function.name().value() + "' as 'io fn'",
              new TextEdit(function.keyword().span(), "io fn")));
    }
  }

  private void arguments(Call call, List<Type> params) {
    problems.arity(call.span(), params.size(), call.arguments().size());
    for (int i = 0; i < call.arguments().size(); i++) {
      check(call.arguments().get(i), i < params.size() ? params.get(i) : UNKNOWN);
    }
  }

  private Type construct(Expression expr, List<Expression> args, Type expected) {
    Expression target = expr instanceof Call c ? c.callee() : expr;
    String name = Symbols.path(target);
    Type owner = expected;
    if (name.equals("Some") || name.equals("None") || name.equals("Ok") || name.equals("Err")) {
      String required = name.equals("Some") || name.equals("None") ? "Option" : "Result";
      if (expected.equals(UNKNOWN)) {
        if (name.equals("Some") && args.size() == 1) {
          return new Type("Option", List.of(check(args.getFirst(), UNKNOWN)));
        }
        problems.error(
            E201_TYPE_ANNOTATION_NEEDED, expr.span(), "Provide an explicit " + required + " type");
        return UNKNOWN;
      }
      if (!expected.name().equals(required)) {
        problems.error(
            E202_TYPE_MISMATCH, expr.span(), "Expected " + expected + ", found " + required);
        return UNKNOWN;
      }
    } else if (target instanceof Member member
        && member.target() instanceof Name n
        && symbols.declarations.get(n.identifier().value()) instanceof Sum) {
      owner = new Type(n.identifier().value());
    } else if (target instanceof Name n) {
      return problems.unknown(n.identifier(), symbols.declarations.keySet());
    } else {
      return unknownCall(target, args);
    }
    var variants = symbols.variants(owner);
    if (!variants.containsKey(name)) {
      return problems.unknown(((Member) target).name(), variants.keySet());
    }
    if (expr instanceof Call c) {
      arguments(c, variants.get(name));
    } else {
      problems.arity(expr.span(), variants.get(name).size(), 0);
    }
    return owner;
  }

  private Type record(RecordLiteral literal) {
    String name = Symbols.path(literal.type());
    if (!(symbols.declarations.get(name) instanceof Struct s)) {
      problems.error(E101_UNKNOWN_SYMBOL, literal.type().span(), "Unknown record '" + name + "'");
      return UNKNOWN;
    }
    Map<String, Type> fields = new LinkedHashMap<>();
    for (Parameter param : s.fields()) {
      fields.put(param.name().value(), Type.from(param.type()));
    }
    for (FieldInit field : literal.fields()) {
      if (!fields.containsKey(field.name().value())) {
        problems.unknown(field.name(), fields.keySet());
      } else {
        check(field.value(), fields.remove(field.name().value()));
      }
    }
    if (!fields.isEmpty()) {
      problems.error(E203_WRONG_ARITY, literal.span(), "Missing fields " + fields.keySet());
    }
    return new Type(name);
  }

  private Type propagate(Propagate p) {
    Type operand = check(p.operand(), UNKNOWN);
    Type result = Type.from(function.result());
    if (operand.equals(UNKNOWN)) {
      return UNKNOWN;
    }
    if (operand.name().equals(result.name())
        && (operand.name().equals("Option")
            || operand.name().equals("Result")
                && operand.arguments().getLast().equals(result.arguments().getLast()))) {
      return operand.arguments().getFirst();
    }
    problems.error(
        E206_INVALID_TRY_OPERATOR,
        p.span(),
        "Cannot propagate " + operand + " from a function returning " + result);
    return UNKNOWN;
  }

  private Type match(Match m, Type expected) {
    Type subject = check(m.subject(), UNKNOWN);
    var variants = symbols.variants(subject);
    if (variants.isEmpty()) {
      if (!subject.equals(UNKNOWN)) {
        problems.error(
            E202_TYPE_MISMATCH, m.subject().span(), "Expected an enum, Option or Result");
      }
      return UNKNOWN;
    }
    var remaining = new LinkedHashSet<>(variants.keySet());
    Type result = expected;
    for (Match.Arm arm : m.arms()) {
      String name = arm.variant().value();
      boolean wildcard = name.equals("_");
      if (!wildcard && !variants.containsKey(name)) {
        problems.unknown(arm.variant(), variants.keySet());
        continue;
      }
      if (remaining.isEmpty() || !wildcard && !remaining.remove(name)) {
        problems.error(E205_UNREACHABLE_ARM, arm.variant().span(), "Unreachable match arm");
        continue;
      }
      if (wildcard) {
        remaining.clear();
      }
      var params = variants.getOrDefault(name, List.of());
      var outer = new HashSet<>(locals.keySet());
      if (problems.arity(arm.variant().span(), params.size(), arm.bindings().size())) {
        for (int i = 0; i < params.size(); i++) {
          bind(arm.bindings().get(i), params.get(i));
        }
      }
      Type body = check(arm.body(), result);
      if (result.equals(UNKNOWN)) {
        result = body;
      }
      leave(outer);
    }
    if (!remaining.isEmpty()) {
      String missing = String.join(", ", remaining);
      Span end = m.span();
      int col = end.endCol() - 1;
      StringBuilder snippet = new StringBuilder("\n");
      for (String key : remaining) {
        int count = variants.get(key).size();
        snippet.append(key);
        if (count > 0) {
          snippet
              .append("(")
              .append(String.join(", ", Collections.nCopies(count, "_")))
              .append(")");
        }
        snippet.append(" -> todo()\n");
      }
      problems.report(
          E204_NON_EXHAUSTIVE_MATCH,
          m.span(),
          "Missing variants " + missing,
          missing,
          "",
          List.copyOf(remaining),
          new SuggestedFix(
              "Add missing match arms",
              new TextEdit(new Span(end.endLine(), col, end.endLine(), col), snippet.toString())));
    }
    return result;
  }
}
