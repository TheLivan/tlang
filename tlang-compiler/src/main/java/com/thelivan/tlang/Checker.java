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
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E106_SHADOWED_BINDING;
import static com.thelivan.tlang.diag.ErrorCode.E107_UNUSED_BINDING;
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
  private Declaration.Const constant;
  private int depth;

  Checker(Symbols symbols, Problems problems, boolean build) {
    this.build = build;
    this.symbols = symbols;
    this.problems = problems;
  }

  Checked check(SourceModule module) {
    for (Declaration decl : module.declarations()) {
      if (decl instanceof Function f) {
        function = f;
        constant = null;
        locals.clear();
        mutable.clear();
        unused.clear();
        for (Parameter p : f.parameters()) {
          bind(p.name(), symbols.type(p.type()), false);
        }
        check(f.body(), symbols.type(f.result()));
        unused.values().forEach(this::unusedBinding);
      } else if (decl instanceof Declaration.Const c) {
        function = null;
        constant = c;
        locals.clear();
        mutable.clear();
        unused.clear();
        check(c.value(), symbols.type(c.type()));
        unused.values().forEach(this::unusedBinding);
      }
    }
    function = null;
    constant = null;
    symbols.checkUnusedImports();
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
                b.annotation().filter(symbols::validate).map(symbols::type).orElse(UNKNOWN);
            Type value = check(b.value(), annotation);
            bind(b.name(), value.equals(NEVER) ? annotation : value, b.mutable());
            yield value.equals(NEVER) ? NEVER : UNIT;
          }
          case Assign a -> {
            String name = a.name().value();
            Type type = locals.get(name);
            Type value;
            if (type == null) {
              ConstRef ref = constant(name);
              if (ref != null) {
                problems.error(
                    E304_ASSIGN_TO_IMMUTABLE,
                    a.name().span(),
                    "Cannot assign to immutable binding '" + name + "'");
                value = check(a.value(), ref.owner().type(ref.declaration().type()));
              } else {
                problems.unknown(a.name(), locals.keySet());
                value = check(a.value(), UNKNOWN);
              }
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
            Type result = function == null ? UNIT : symbols.type(function.result());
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
            ConstRef ref = constant(name);
            if (ref != null) {
              targets.put(n, new Checked.Target.Const(ref.module(), name));
              yield ref.owner().type(ref.declaration().type());
            }
            yield problems.unknown(n.identifier(), locals.keySet());
          }
          case Call call -> call(call, call.callee(), call.arguments(), call.span(), expected);
          case Pipe pipe ->
              call(pipe, pipe.step().callee(), pipe.arguments(), pipe.step().span(), expected);
          case Member m -> member(m, expected);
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

  private record EnumRef(String module, Symbols owner, Sum declaration) {}

  private record ConstRef(String module, Symbols owner, Declaration.Const declaration) {}

  private ConstRef constant(String name) {
    if (symbols.declarations.get(name) instanceof Declaration.Const c) {
      return new ConstRef(symbols.module, symbols, c);
    }
    Symbols.Imported imported = symbols.imported(name);
    if (imported != null && !imported.qualified()) {
      Symbols target = symbols.project.get(imported.module());
      if (target != null && target.declarations.get(name) instanceof Declaration.Const c) {
        symbols.useImport(name);
        return new ConstRef(imported.module(), target, c);
      }
    }
    return null;
  }

  private EnumRef enumType(Token name) {
    if (symbols.declarations.get(name.value()) instanceof Sum sum) {
      return new EnumRef(symbols.module, symbols, sum);
    }
    Symbols.Imported imported = symbols.imported(name.value());
    if (imported != null && !imported.qualified()) {
      Symbols target = symbols.project.get(imported.module());
      if (target != null && target.declarations.get(name.value()) instanceof Sum sum) {
        symbols.useImport(name.value());
        return new EnumRef(imported.module(), target, sum);
      }
    }
    return null;
  }

  private Type functionCall(
      Expression expr,
      Function f,
      Symbols owner,
      String displayName,
      List<Expression> args,
      Span span) {
    if (f.io()) {
      effect(span, displayName);
    }
    arguments(span, args, owner.types(f.parameters()));
    targets.put(expr, new Checked.Target.Function(owner.module, f.name().value()));
    return owner.type(f.result());
  }

  private Type call(
      Expression expr, Expression callee, List<Expression> args, Span span, Type expected) {
    String name = Symbols.path(callee);
    if (callee instanceof Name n) {
      String id = n.identifier().value();
      if (symbols.declarations.get(id) instanceof Function f) {
        return functionCall(expr, f, symbols, name, args, span);
      }
      Symbols.Imported imported = symbols.imported(id);
      if (imported != null && !imported.qualified()) {
        symbols.useImport(id);
        if (Stdlib.hasModule(imported.module())) {
          return standardCall(expr, callee, args, span, imported.module(), id, expected);
        }
        Symbols target = symbols.project.get(imported.module());
        if (target != null && target.declarations.get(id) instanceof Function f) {
          return functionCall(expr, f, target, name, args, span);
        }
        return unknownCall(callee, args);
      }
    }
    if (callee instanceof Member member && member.target() instanceof Name aliasName) {
      Symbols.Imported imported = symbols.imported(aliasName.identifier().value());
      if (imported != null && imported.qualified()) {
        symbols.useImport(aliasName.identifier().value());
        String targetModule = imported.module();
        if (Stdlib.hasModule(targetModule)) {
          return standardCall(
              expr, callee, args, span, targetModule, member.name().value(), expected);
        }
        Symbols target = symbols.project.get(targetModule);
        Declaration decl = target == null ? null : target.declarations.get(member.name().value());
        if (decl == null) {
          return unknownCall(callee, args);
        }
        if (!decl.exported()) {
          symbols.reportPrivate(member.name(), targetModule);
        }
        if (decl instanceof Function f) {
          return functionCall(expr, f, target, name, args, span);
        }
        return unknownCall(callee, args);
      }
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
    if (function == null) {
      problems.error(
          E301_IMPURE_CALL,
          span,
          "Constant '"
              + (constant == null ? "" : constant.name().value())
              + "' cannot call io function '"
              + name
              + "'");
      return;
    }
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

  private Type member(Member m, Type expected) {
    List<Token> parts = Symbols.parts(m);
    if (!parts.isEmpty() && !locals.containsKey(parts.getFirst().value())) {
      if (parts.size() == 2) {
        Token first = parts.get(0);
        Token second = parts.get(1);
        Symbols.Imported imported = symbols.imported(first.value());
        if (imported != null && imported.qualified()) {
          symbols.useImport(first.value());
          String moduleName = imported.module();
          Symbols target = symbols.project.get(moduleName);
          if (target != null) {
            Declaration decl = target.declarations.get(second.value());
            if (decl == null) {
              return problems.unknown(second, target.declarations.keySet());
            }
            if (!decl.exported()) {
              symbols.reportPrivate(second, moduleName);
            }
            if (decl instanceof Declaration.Const c) {
              targets.put(m, new Checked.Target.Const(moduleName, c.name().value()));
              return target.type(c.type());
            }
            return problems.unknown(second, target.declarations.keySet());
          }
          return problems.unknown(second, List.of());
        }
        EnumRef ref = enumType(first);
        if (ref != null) {
          return constructVariant(m, ref, second, List.of(), m.span());
        }
      } else if (parts.size() == 3) {
        Token alias = parts.get(0);
        Symbols.Imported imported = symbols.imported(alias.value());
        if (imported != null && imported.qualified() && !Stdlib.hasModule(imported.module())) {
          symbols.useImport(alias.value());
          String moduleName = imported.module();
          Symbols target = symbols.project.get(moduleName);
          Declaration decl = target == null ? null : target.declarations.get(parts.get(1).value());
          if (decl instanceof Sum sum) {
            if (!decl.exported()) {
              symbols.reportPrivate(parts.get(1), moduleName);
            }
            return constructVariant(
                m, new EnumRef(moduleName, target, sum), parts.get(2), List.of(), m.span());
          }
          if (decl != null) {
            if (!decl.exported()) {
              symbols.reportPrivate(parts.get(1), moduleName);
            }
          }
          return problems.unknown(
              parts.get(1), target == null ? List.of() : target.declarations.keySet());
        }
      }
    }
    Type owner = check(m.target(), UNKNOWN);
    Symbols ownerSymbols = symbols.of(owner.module());
    List<Parameter> fields =
        ownerSymbols.declarations.get(owner.name()) instanceof Struct s ? s.fields() : List.of();
    for (Parameter p : fields) {
      if (p.name().value().equals(m.name().value())) {
        targets.put(m, new Checked.Target.Field(p.name().value()));
        return ownerSymbols.type(p.type());
      }
    }
    return problems.unknown(m.name(), fields.stream().map(p -> p.name().value()).toList());
  }

  private Type constructVariant(
      Expression expr, EnumRef ref, Token variantToken, List<Expression> args, Span span) {
    Type owner = new Type(ref.module(), ref.declaration().name().value(), List.of());
    var variants = ref.owner().variants(owner);
    String key = owner.name() + "." + variantToken.value();
    if (!variants.containsKey(key)) {
      return problems.unknown(variantToken, variants.keySet());
    }
    arguments(span, args, variants.get(key));
    targets.put(expr, new Checked.Target.Variant(owner, variantToken.value()));
    return owner;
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
      var variants = symbols.variants(owner);
      if (!variants.containsKey(name)) {
        return problems.unknown(((Member) target).name(), variants.keySet());
      }
      arguments(span, args, variants.get(name));
      targets.put(expr, new Checked.Target.Variant(owner, name));
      return owner;
    }
    List<Token> parts = Symbols.parts(target);
    if (parts.size() == 2) {
      EnumRef ref = enumType(parts.get(0));
      if (ref != null) {
        return constructVariant(expr, ref, parts.get(1), args, span);
      }
    } else if (parts.size() == 3) {
      Token alias = parts.get(0);
      Symbols.Imported imported = symbols.imported(alias.value());
      if (imported != null && imported.qualified() && !Stdlib.hasModule(imported.module())) {
        symbols.useImport(alias.value());
        Symbols targetSymbols = symbols.project.get(imported.module());
        Declaration decl =
            targetSymbols == null ? null : targetSymbols.declarations.get(parts.get(1).value());
        if (decl instanceof Sum sum) {
          if (!decl.exported()) {
            symbols.reportPrivate(parts.get(1), imported.module());
          }
          return constructVariant(
              expr, new EnumRef(imported.module(), targetSymbols, sum), parts.get(2), args, span);
        }
        if (decl != null) {
          if (!decl.exported()) {
            symbols.reportPrivate(parts.get(1), imported.module());
          }
          return unknownCall(target, args);
        }
        return problems.unknown(
            parts.get(1), targetSymbols == null ? List.of() : targetSymbols.declarations.keySet());
      }
    }
    if (target instanceof Name n) {
      return problems.unknown(n.identifier(), symbols.declarations.keySet());
    }
    return unknownCall(target, args);
  }

  private Type record(RecordLiteral literal) {
    List<Token> parts = Symbols.parts(literal.type());
    String moduleName = null;
    Symbols owner = null;
    Token nameToken = null;
    Declaration decl = null;
    if (parts.size() == 1) {
      nameToken = parts.get(0);
      Symbols.Imported imported = symbols.imported(nameToken.value());
      if (imported != null && !imported.qualified()) {
        symbols.useImport(nameToken.value());
        moduleName = imported.module();
        owner = symbols.project.get(moduleName);
        decl = owner == null ? null : owner.declarations.get(nameToken.value());
        if (decl == null && owner != null) {
          return problems.unknown(nameToken, owner.declarations.keySet());
        }
      } else {
        moduleName = symbols.module;
        owner = symbols;
        decl = symbols.declarations.get(nameToken.value());
      }
    } else if (parts.size() == 2) {
      Token alias = parts.get(0);
      nameToken = parts.get(1);
      Symbols.Imported imported = symbols.imported(alias.value());
      if (imported != null && imported.qualified()) {
        symbols.useImport(alias.value());
        moduleName = imported.module();
        owner = symbols.project.get(moduleName);
        if (owner != null) {
          decl = owner.declarations.get(nameToken.value());
          if (decl == null) {
            return problems.unknown(nameToken, owner.declarations.keySet());
          }
          if (!decl.exported()) {
            symbols.reportPrivate(nameToken, moduleName);
          }
        }
      }
    }
    if (!(decl instanceof Struct s) || owner == null || moduleName == null) {
      problems.error(
          E101_UNKNOWN_SYMBOL,
          literal.type().span(),
          "Unknown record '" + Symbols.path(literal.type()) + "'");
      return UNKNOWN;
    }
    Map<String, Type> fields = new LinkedHashMap<>();
    for (Parameter param : s.fields()) {
      fields.put(param.name().value(), owner.type(param.type()));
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
    targets.put(literal, new Checked.Target.Record(moduleName, s));
    return new Type(moduleName, s.name().value(), List.of());
  }

  private Type update(Update update) {
    Type target = check(update.target(), UNKNOWN);
    if (target.equals(UNKNOWN)) {
      update.fields().forEach(field -> check(field.value(), UNKNOWN));
      return UNKNOWN;
    }
    Symbols owner = symbols.of(target.module());
    if (!(owner.declarations.get(target.name()) instanceof Struct s)) {
      problems.error(
          E202_TYPE_MISMATCH, update.target().span(), "Expected a record, found " + target);
      update.fields().forEach(field -> check(field.value(), UNKNOWN));
      return UNKNOWN;
    }
    Map<String, Type> fields = new LinkedHashMap<>();
    for (Parameter param : s.fields()) {
      fields.put(param.name().value(), owner.type(param.type()));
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
    targets.put(update, new Checked.Target.Record(target.module(), s));
    return target;
  }

  private Type propagate(Propagate p) {
    Type operand = check(p.operand(), UNKNOWN);
    Type result = function == null ? UNIT : symbols.type(function.result());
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

  private String matchKey(Type subject, Token arm) {
    String raw = arm.value();
    if (subject.name().equals("Option") || subject.name().equals("Result")) {
      return raw;
    }
    String[] segments = raw.split("\\.");
    if (segments.length == 3 && segments[1].equals(subject.name())) {
      Symbols.Imported imported = symbols.imported(segments[0]);
      if (imported != null && imported.qualified() && imported.module().equals(subject.module())) {
        symbols.useImport(segments[0]);
        return segments[1] + "." + segments[2];
      }
    }
    return raw;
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
      String rawName = arm.variant().value();
      boolean wildcard = rawName.equals("_");
      String name = wildcard ? rawName : matchKey(subject, arm.variant());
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
