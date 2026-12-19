package com.thelivan.tlang;

import static com.thelivan.tlang.Type.BOOL;
import static com.thelivan.tlang.Type.FLOAT;
import static com.thelivan.tlang.Type.INT;
import static com.thelivan.tlang.Type.NEVER;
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
import static com.thelivan.tlang.diag.ErrorCode.E210_NOT_HASHABLE;
import static com.thelivan.tlang.diag.ErrorCode.E301_IMPURE_CALL;
import static com.thelivan.tlang.diag.ErrorCode.E304_ASSIGN_TO_IMMUTABLE;

import com.thelivan.tlang.ast.Assign;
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
import com.thelivan.tlang.ast.ForLoop;
import com.thelivan.tlang.ast.InterpolatedString;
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
import com.thelivan.tlang.ast.Unary;
import com.thelivan.tlang.ast.UnaryOp;
import com.thelivan.tlang.ast.Update;
import com.thelivan.tlang.ast.WhileLoop;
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
import java.util.Optional;
import java.util.Set;

final class Checker {
  private final Symbols symbols;
  private final boolean build;
  private final Problems problems;
  private final Map<Expression, Type> types = new IdentityHashMap<>();
  private final Map<Expression, Checked.Target> targets = new IdentityHashMap<>();
  private final Map<String, Type> locals = new LinkedHashMap<>();
  private final Set<String> mutable = new HashSet<>();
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

  Checked check(SourceModule module) {
    for (Token token : module.imports()) {
      if (!Stdlib.hasModule(token.value())) {
        problems.error(E102_UNKNOWN_MODULE, token.span(), "Unknown module '" + token.value() + "'");
      } else if (imports.putIfAbsent(token.value(), token) != null) {
        problems.error(E104_DUPLICATE_DECLARATION, token.span(), "Duplicate import");
      }
    }
    for (Declaration decl : module.declarations()) {
      if (decl instanceof Function f) {
        function = f;
        locals.clear();
        mutable.clear();
        unused.clear();
        for (Parameter p : f.parameters()) {
          bind(p.name(), Type.from(p.type()), false);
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
    return new Checked(types, targets);
  }

  private void bind(Token token, Type type, boolean isMutable) {
    String name = token.value();
    if (name.equals("_")) {
      return;
    }
    if (locals.putIfAbsent(name, type) != null) {
      problems.error(E106_SHADOWED_BINDING, token.span(), "Binding '" + name + "' already exists");
    } else {
      if (isMutable) {
        mutable.add(name);
      }
      if (!name.startsWith("_")) {
        unused.put(name, token);
      }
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
            Type value = check(b.value(), annotation);
            bind(b.name(), value.equals(NEVER) ? annotation : value, b.mutable());
            yield value.equals(NEVER) ? NEVER : UNIT;
          }
          case Assign a -> {
            String name = a.name().value();
            Type type = locals.get(name);
            Type value;
            if (type == null) {
              problems.unknown(a.name(), locals.keySet());
              value = check(a.value(), UNKNOWN);
            } else {
              if (!mutable.contains(name)) {
                problems.error(
                    E304_ASSIGN_TO_IMMUTABLE,
                    a.name().span(),
                    "Cannot assign to immutable binding '" + name + "'");
              }
              value = check(a.value(), type);
            }
            targets.put(a, new Checked.Target.Local(name));
            yield value.equals(NEVER) ? NEVER : UNIT;
          }
          case ForLoop loop -> {
            Type element = listElement(loop.iterable(), UNKNOWN);
            var outer = new HashSet<>(locals.keySet());
            bind(loop.variable(), element, false);
            check(loop.body(), UNIT);
            leave(outer);
            yield UNIT;
          }
          case WhileLoop loop -> {
            check(loop.condition(), BOOL);
            check(loop.body(), UNIT);
            yield UNIT;
          }
          case Return ret -> {
            Type result = Type.from(function.result());
            if (ret.value().isPresent()) {
              check(ret.value().get(), result);
            } else {
              problems.mismatch(ret.span(), result, UNIT);
            }
            yield NEVER;
          }
          case Literal literal -> literal(literal);
          case ListLiteral list -> list(list, expected);
          case MapLiteral map -> map(map, expected);
          case InterpolatedString string -> {
            for (var part : string.parts()) {
              if (part instanceof InterpolatedString.Embedded embedded) {
                check(embedded.expression(), UNKNOWN);
              }
            }
            yield STR;
          }
          case Name n when n.identifier().value().equals("None") ->
              construct(n, n, List.of(), n.span(), expected);
          case Name n -> {
            String name = n.identifier().value();
            unused.remove(name);
            if (locals.containsKey(name)) {
              targets.put(n, new Checked.Target.Local(name));
              yield locals.get(name);
            }
            yield problems.unknown(n.identifier(), locals.keySet());
          }
          case Call call -> call(call, call.callee(), call.arguments(), call.span(), expected);
          case Pipe pipe ->
              call(pipe, pipe.step().callee(), pipe.arguments(), pipe.step().span(), expected);
          case Member m
              when m.target() instanceof Name n
                  && symbols.declarations.get(n.identifier().value()) instanceof Sum ->
              construct(m, m, List.of(), m.span(), expected);
          case Member m -> {
            Type owner = check(m.target(), UNKNOWN);
            List<Parameter> fields =
                symbols.declarations.get(owner.name()) instanceof Struct s ? s.fields() : List.of();
            yield fields.stream()
                .filter(p -> p.name().value().equals(m.name().value()))
                .map(
                    p -> {
                      targets.put(m, new Checked.Target.Field(p.name().value()));
                      return Type.from(p.type());
                    })
                .findFirst()
                .orElseGet(
                    () ->
                        problems.unknown(
                            m.name(), fields.stream().map(p -> p.name().value()).toList()));
          }
          case RecordLiteral record -> record(record);
          case Update update -> update(update);
          case Propagate p -> propagate(p);
          case Match m -> match(m, expected);
          case Conditional c -> {
            check(c.condition(), BOOL);
            Type thenType = check(c.thenBranch(), expected);
            if (thenType.equals(NEVER)) {
              yield check(c.elseBranch(), expected);
            }
            Type elseType = check(c.elseBranch(), thenType);
            yield thenType.equals(UNKNOWN) ? elseType : thenType;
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
    boolean diverged = false;
    for (int i = 0; i < block.items().size(); i++) {
      Expression item = block.items().get(i);
      boolean last = i == block.items().size() - 1;
      result = check(item, last ? expected : UNKNOWN);
      if (result.equals(NEVER)) {
        diverged = true;
      }
      if (!last && !result.equals(UNIT) && !result.equals(UNKNOWN) && !result.equals(NEVER)) {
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
    return diverged ? NEVER : result;
  }

  private void leave(Set<String> outer) {
    locals.keySet().removeIf(key -> !outer.contains(key));
    mutable.removeIf(key -> !outer.contains(key));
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
    return listType(element);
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

  private Type call(
      Expression expr, Expression callee, List<Expression> args, Span span, Type expected) {
    String name = Symbols.path(callee);
    if (symbols.declarations.get(name) instanceof Function f) {
      if (f.io()) {
        effect(span, name);
      }
      arguments(span, args, Symbols.types(f.parameters()));
      targets.put(expr, new Checked.Target.Function(name));
      return Type.from(f.result());
    }
    if (name.equals("todo")) {
      problems.arity(span, 0, args.size());
      problems
          .bag()
          .add(
              new Diagnostic(
                  build ? ErrorCode.E401_TODO_IN_BUILD : ErrorCode.W401,
                  build ? Severity.ERROR : Severity.WARNING,
                  problems.file(),
                  span,
                  "Replace todo() before building",
                  "",
                  "todo()",
                  List.of(),
                  List.of()));
      return expected;
    }
    if (name.equals("panic")) {
      problems.arity(span, 1, args.size());
      for (Expression arg : args) {
        check(arg, STR);
      }
      targets.put(expr, new Checked.Target.Panic());
      return NEVER;
    }
    if (callee instanceof Member member && member.target() instanceof Name n) {
      String module = "std." + n.identifier().value();
      if (imports.containsKey(module)) {
        usedImports.add(module);
        return standardCall(expr, callee, args, span, module, member.name().value(), expected);
      }
    }
    return construct(expr, callee, args, span, expected);
  }

  private Type standardCall(
      Expression expr,
      Expression callee,
      List<Expression> args,
      Span span,
      String module,
      String member,
      Type expected) {
    Optional<Stdlib.Function> found = Stdlib.lookup(module, member);
    if (found.isEmpty()) {
      return unknownCall(callee, args);
    }
    Stdlib.Function fn = found.get();
    if (fn.io()) {
      effect(span, Symbols.path(callee));
    }
    targets.put(expr, new Checked.Target.Std(fn));
    return switch (fn.signature()) {
      case Stdlib.Signature.Fixed(var params, var result) -> {
        arguments(span, args, params);
        yield result;
      }
      case Stdlib.Signature.ListGeneric list -> listCall(span, args, list, expected);
      case Stdlib.Signature.MapGeneric map -> mapCall(span, args, map, expected);
      case Stdlib.Signature.SetGeneric set -> setCall(span, args, set, expected);
    };
  }

  private static Type listType(Type element) {
    return element.equals(UNKNOWN) ? UNKNOWN : new Type("List", List.of(element));
  }

  private static Type optionType(Type element) {
    return element.equals(UNKNOWN) ? UNKNOWN : new Type("Option", List.of(element));
  }

  private static Type mapType(Type key, Type value) {
    return key.equals(UNKNOWN) || value.equals(UNKNOWN)
        ? UNKNOWN
        : new Type("Map", List.of(key, value));
  }

  private static Type setType(Type element) {
    return element.equals(UNKNOWN) ? UNKNOWN : new Type("Set", List.of(element));
  }

  private static boolean isEmptyList(Expression expr) {
    while (expr instanceof Paren paren) {
      expr = paren.expression();
    }
    return expr instanceof ListLiteral list && list.elements().isEmpty();
  }

  private static boolean isEmptyMap(Expression expr) {
    while (expr instanceof Paren paren) {
      expr = paren.expression();
    }
    if (expr instanceof MapLiteral map) {
      return map.entries().isEmpty();
    }
    return expr instanceof Call call
        && Symbols.path(call.callee()).equals("map.empty")
        && call.arguments().isEmpty();
  }

  private static boolean isEmptySet(Expression expr) {
    while (expr instanceof Paren paren) {
      expr = paren.expression();
    }
    return expr instanceof Call call
        && Symbols.path(call.callee()).equals("set.empty")
        && call.arguments().isEmpty();
  }

  private Type map(MapLiteral map, Type expected) {
    boolean hint = expected.name().equals("Map");
    Type keyType = hint ? expected.arguments().getFirst() : UNKNOWN;
    Type valueType = hint ? expected.arguments().getLast() : UNKNOWN;
    if (map.entries().isEmpty() && keyType.equals(UNKNOWN)) {
      problems.error(E201_TYPE_ANNOTATION_NEEDED, map.span(), "Provide a type for the empty map");
      return UNKNOWN;
    }
    for (MapLiteral.Entry entry : map.entries()) {
      Type key = check(entry.key(), keyType);
      if (keyType.equals(UNKNOWN)) {
        keyType = key;
      }
      Type value = check(entry.value(), valueType);
      if (valueType.equals(UNKNOWN)) {
        valueType = value;
      }
    }
    if (!map.entries().isEmpty() && !keyType.equals(UNKNOWN) && !symbols.isHashable(keyType)) {
      problems.error(
          E210_NOT_HASHABLE,
          map.entries().getFirst().key().span(),
          "Type '" + keyType + "' is not Hashable");
    }
    return mapType(keyType, valueType);
  }

  private Type listElement(Expression expr, Type expectedList) {
    Type actual = check(expr, expectedList);
    if (actual.equals(UNKNOWN)) {
      return UNKNOWN;
    }
    if (actual.name().equals("List")) {
      return actual.arguments().getFirst();
    }
    if (expectedList.equals(UNKNOWN)) {
      problems.report(
          E202_TYPE_MISMATCH,
          expr.span(),
          "Expected List[T], found " + actual,
          "List[T]",
          actual.toString(),
          List.of());
    }
    return UNKNOWN;
  }

  private Type listCall(
      Span span, List<Expression> args, Stdlib.Signature.ListGeneric kind, Type expected) {
    boolean query =
        kind == Stdlib.Signature.ListGeneric.LEN || kind == Stdlib.Signature.ListGeneric.IS_EMPTY;
    if (!problems.arity(span, query ? 1 : 2, args.size())) {
      for (Expression arg : args) {
        if (!isEmptyList(arg)) {
          check(arg, UNKNOWN);
        }
      }
      return UNKNOWN;
    }
    Expression xs = args.getFirst();
    if (query) {
      listElement(xs, UNKNOWN);
      return kind == Stdlib.Signature.ListGeneric.LEN ? INT : BOOL;
    }

    Expression other = args.getLast();
    if (kind == Stdlib.Signature.ListGeneric.GET) {
      Type hint =
          expected.name().equals("Option") ? listType(expected.arguments().getFirst()) : UNKNOWN;
      Type element = listElement(xs, hint);
      check(other, INT);
      return hint.equals(UNKNOWN) ? optionType(element) : expected;
    }

    boolean concat = kind == Stdlib.Signature.ListGeneric.CONCAT;
    Type hint = expected.name().equals("List") ? expected : UNKNOWN;
    // With no result type, push([], value) and concat([], ys) can infer T from the right.
    if (hint.equals(UNKNOWN) && isEmptyList(xs) && !(concat && isEmptyList(other))) {
      Type element = concat ? listElement(other, UNKNOWN) : check(other, UNKNOWN);
      Type inferred = listType(element);
      if (!inferred.equals(UNKNOWN)) {
        check(xs, inferred);
      }
      return inferred;
    }

    Type element = listElement(xs, hint);
    if (!concat) {
      check(other, element);
    } else if (!element.equals(UNKNOWN) || !isEmptyList(other)) {
      listElement(other, listType(element));
    }
    return hint.equals(UNKNOWN) ? listType(element) : hint;
  }

  private Type mapValue(Expression expr, Type expectedMap) {
    Type actual = check(expr, expectedMap);
    if (actual.equals(UNKNOWN)) {
      return UNKNOWN;
    }
    if (actual.name().equals("Map")) {
      return actual;
    }
    if (expectedMap.equals(UNKNOWN)) {
      problems.report(
          E202_TYPE_MISMATCH,
          expr.span(),
          "Expected Map[K, V], found " + actual,
          "Map[K, V]",
          actual.toString(),
          List.of());
    }
    return UNKNOWN;
  }

  private Type mapCall(
      Span span, List<Expression> args, Stdlib.Signature.MapGeneric kind, Type expected) {
    int arity =
        switch (kind) {
          case EMPTY -> 0;
          case LEN, KEYS, VALUES -> 1;
          case GET, REMOVE, CONTAINS_KEY -> 2;
          case PUT -> 3;
        };
    if (!problems.arity(span, arity, args.size())) {
      for (Expression arg : args) {
        if (!isEmptyMap(arg)) {
          check(arg, UNKNOWN);
        }
      }
      return UNKNOWN;
    }
    if (kind == Stdlib.Signature.MapGeneric.EMPTY) {
      if (!expected.name().equals("Map")) {
        problems.error(E201_TYPE_ANNOTATION_NEEDED, span, "Provide a type for the empty map");
        return UNKNOWN;
      }
      return expected;
    }
    if (kind == Stdlib.Signature.MapGeneric.PUT) {
      return putCall(args, expected);
    }
    Type hint =
        expected.name().equals("Map") && kind == Stdlib.Signature.MapGeneric.REMOVE
            ? expected
            : UNKNOWN;
    Type map = mapValue(args.getFirst(), hint);
    Type key = map.name().equals("Map") ? map.arguments().getFirst() : UNKNOWN;
    Type value = map.name().equals("Map") ? map.arguments().getLast() : UNKNOWN;
    return switch (kind) {
      case LEN -> INT;
      case KEYS -> listType(key);
      case VALUES -> listType(value);
      case GET -> {
        check(args.get(1), key);
        yield optionType(value);
      }
      case REMOVE -> {
        check(args.get(1), key);
        yield hint.equals(UNKNOWN) ? mapType(key, value) : hint;
      }
      case CONTAINS_KEY -> {
        check(args.get(1), key);
        yield BOOL;
      }
      case EMPTY, PUT -> throw new IllegalStateException("Handled above");
    };
  }

  private Type putCall(List<Expression> args, Type expected) {
    Type expectedMap = expected.name().equals("Map") ? expected : UNKNOWN;
    Expression mapExpr = args.getFirst();
    Expression keyExpr = args.get(1);
    Expression valueExpr = args.get(2);
    if (expectedMap.equals(UNKNOWN) && isEmptyMap(mapExpr)) {
      Type key = check(keyExpr, UNKNOWN);
      Type value = check(valueExpr, UNKNOWN);
      if (!key.equals(UNKNOWN) && !symbols.isHashable(key)) {
        problems.error(E210_NOT_HASHABLE, keyExpr.span(), "Type '" + key + "' is not Hashable");
      }
      Type map = mapType(key, value);
      if (!map.equals(UNKNOWN)) {
        check(mapExpr, map);
      }
      return map;
    }
    Type map = mapValue(mapExpr, expectedMap);
    Type key = map.name().equals("Map") ? map.arguments().getFirst() : UNKNOWN;
    Type value = map.name().equals("Map") ? map.arguments().getLast() : UNKNOWN;
    check(keyExpr, key);
    check(valueExpr, value);
    return expectedMap.equals(UNKNOWN) ? mapType(key, value) : expectedMap;
  }

  private Type setValue(Expression expr, Type expectedSet) {
    Type actual = check(expr, expectedSet);
    if (actual.equals(UNKNOWN)) {
      return UNKNOWN;
    }
    if (actual.name().equals("Set")) {
      return actual;
    }
    if (expectedSet.equals(UNKNOWN)) {
      problems.report(
          E202_TYPE_MISMATCH,
          expr.span(),
          "Expected Set[T], found " + actual,
          "Set[T]",
          actual.toString(),
          List.of());
    }
    return UNKNOWN;
  }

  private Type setCall(
      Span span, List<Expression> args, Stdlib.Signature.SetGeneric kind, Type expected) {
    int arity =
        switch (kind) {
          case EMPTY -> 0;
          case OF, LEN, TO_LIST -> 1;
          case ADD, REMOVE, CONTAINS -> 2;
        };
    if (!problems.arity(span, arity, args.size())) {
      for (Expression arg : args) {
        if (!isEmptyMap(arg) && !isEmptyList(arg) && !isEmptySet(arg)) {
          check(arg, UNKNOWN);
        }
      }
      return UNKNOWN;
    }
    if (kind == Stdlib.Signature.SetGeneric.EMPTY) {
      if (!expected.name().equals("Set")) {
        problems.error(E201_TYPE_ANNOTATION_NEEDED, span, "Provide a type for the empty set");
        return UNKNOWN;
      }
      return expected;
    }
    if (kind == Stdlib.Signature.SetGeneric.OF) {
      Expression xs = args.getFirst();
      Type hint =
          expected.name().equals("Set")
              ? new Type("List", List.of(expected.arguments().getFirst()))
              : UNKNOWN;
      Type element = listElement(xs, hint);
      if (!element.equals(UNKNOWN) && !symbols.isHashable(element)) {
        problems.error(E210_NOT_HASHABLE, xs.span(), "Type '" + element + "' is not Hashable");
      }
      return expected.name().equals("Set") ? expected : setType(element);
    }
    Type hint =
        expected.name().equals("Set")
                && (kind == Stdlib.Signature.SetGeneric.ADD
                    || kind == Stdlib.Signature.SetGeneric.REMOVE)
            ? expected
            : UNKNOWN;
    Expression setExpr = args.getFirst();
    if (kind == Stdlib.Signature.SetGeneric.ADD && hint.equals(UNKNOWN) && isEmptySet(setExpr)) {
      Expression valueExpr = args.get(1);
      Type element = check(valueExpr, UNKNOWN);
      if (!element.equals(UNKNOWN) && !symbols.isHashable(element)) {
        problems.error(
            E210_NOT_HASHABLE, valueExpr.span(), "Type '" + element + "' is not Hashable");
      }
      Type set = setType(element);
      if (!set.equals(UNKNOWN)) {
        check(setExpr, set);
      }
      return set;
    }
    Type set = setValue(setExpr, hint);
    Type element = set.name().equals("Set") ? set.arguments().getFirst() : UNKNOWN;
    return switch (kind) {
      case LEN -> INT;
      case TO_LIST -> listType(element);
      case CONTAINS -> {
        check(args.get(1), element);
        yield BOOL;
      }
      case ADD, REMOVE -> {
        check(args.get(1), element);
        yield hint.equals(UNKNOWN) ? setType(element) : hint;
      }
      case EMPTY, OF -> throw new IllegalStateException("Handled above");
    };
  }

  private Type unknownCall(Expression target, List<Expression> args) {
    problems.error(
        E101_UNKNOWN_SYMBOL, target.span(), "Unknown callable '" + Symbols.path(target) + "'");
    args.forEach(arg -> check(arg, UNKNOWN));
    return UNKNOWN;
  }

  private void effect(Span span, String name) {
    if (!function.io()) {
      problems.report(
          E301_IMPURE_CALL,
          span,
          "Pure function '" + function.name().value() + "' cannot call io function '" + name + "'",
          "pure fn",
          "io fn",
          List.of(),
          new SuggestedFix(
              "Mark '" + function.name().value() + "' as 'io fn'",
              new TextEdit(function.keyword().span(), "io fn")));
    }
  }

  private void arguments(Span span, List<Expression> args, List<Type> params) {
    problems.arity(span, params.size(), args.size());
    for (int i = 0; i < args.size(); i++) {
      check(args.get(i), i < params.size() ? params.get(i) : UNKNOWN);
    }
  }

  private Type construct(
      Expression expr, Expression target, List<Expression> args, Span span, Type expected) {
    String name = Symbols.path(target);
    Type owner = expected;
    if (name.equals("Some") || name.equals("None") || name.equals("Ok") || name.equals("Err")) {
      String required = name.equals("Some") || name.equals("None") ? "Option" : "Result";
      if (expected.equals(UNKNOWN)) {
        if (name.equals("Some") && args.size() == 1) {
          Type result = optionType(check(args.getFirst(), UNKNOWN));
          if (!result.equals(UNKNOWN)) {
            targets.put(expr, new Checked.Target.Variant(result, name));
          }
          return result;
        }
        problems.error(
            E201_TYPE_ANNOTATION_NEEDED, span, "Provide an explicit " + required + " type");
        return UNKNOWN;
      }
      if (!expected.name().equals(required)) {
        problems.error(E202_TYPE_MISMATCH, span, "Expected " + expected + ", found " + required);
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
    arguments(span, args, variants.get(name));
    targets.put(expr, new Checked.Target.Variant(owner, name));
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
    targets.put(literal, new Checked.Target.Record(s));
    return new Type(name);
  }

  private Type update(Update update) {
    Type target = check(update.target(), UNKNOWN);
    if (target.equals(UNKNOWN)) {
      update.fields().forEach(field -> check(field.value(), UNKNOWN));
      return UNKNOWN;
    }
    if (!(symbols.declarations.get(target.name()) instanceof Struct s)) {
      problems.error(
          E202_TYPE_MISMATCH, update.target().span(), "Expected a record, found " + target);
      update.fields().forEach(field -> check(field.value(), UNKNOWN));
      return UNKNOWN;
    }
    Map<String, Type> fields = new LinkedHashMap<>();
    for (Parameter param : s.fields()) {
      fields.put(param.name().value(), Type.from(param.type()));
    }
    var seen = new HashSet<String>();
    for (FieldInit field : update.fields()) {
      String name = field.name().value();
      if (!fields.containsKey(name)) {
        problems.unknown(field.name(), fields.keySet());
        check(field.value(), UNKNOWN);
      } else if (!seen.add(name)) {
        problems.error(
            E104_DUPLICATE_DECLARATION, field.name().span(), "Duplicate field '" + name + "'");
        check(field.value(), fields.get(name));
      } else {
        check(field.value(), fields.get(name));
      }
    }
    targets.put(update, new Checked.Target.Record(s));
    return target;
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
    boolean sawArm = false;
    boolean allNever = true;
    for (Match.Arm arm : m.arms()) {
      String name = arm.variant().value();
      boolean wildcard = name.equals("_");
      if (!wildcard && !variants.containsKey(name)) {
        problems.unknown(arm.variant(), variants.keySet());
        continue;
      }
      boolean guarded = arm.guard().isPresent();
      if (remaining.isEmpty() || !wildcard && !remaining.contains(name)) {
        problems.error(E205_UNREACHABLE_ARM, arm.variant().span(), "Unreachable match arm");
        continue;
      }
      if (!guarded) {
        if (wildcard) {
          remaining.clear();
        } else {
          remaining.remove(name);
        }
      }
      var params = variants.getOrDefault(name, List.of());
      var outer = new HashSet<>(locals.keySet());
      if (problems.arity(arm.variant().span(), params.size(), arm.bindings().size())) {
        for (int i = 0; i < params.size(); i++) {
          bind(arm.bindings().get(i), params.get(i), false);
        }
      }
      if (guarded) {
        check(arm.guard().get(), BOOL);
      }
      sawArm = true;
      Type body = check(arm.body(), result);
      if (!body.equals(NEVER)) {
        allNever = false;
        if (result.equals(UNKNOWN)) {
          result = body;
        }
      }
      leave(outer);
    }
    if (sawArm && allNever) {
      result = NEVER;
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
