package com.thelivan.tlang;

import static com.thelivan.tlang.Type.BOOL;
import static com.thelivan.tlang.Type.INT;
import static com.thelivan.tlang.Type.UNKNOWN;
import static com.thelivan.tlang.diag.ErrorCode.E201_TYPE_ANNOTATION_NEEDED;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E210_NOT_HASHABLE;

import com.thelivan.tlang.ast.Call;
import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.ListLiteral;
import com.thelivan.tlang.ast.MapLiteral;
import com.thelivan.tlang.ast.Paren;
import com.thelivan.tlang.diag.Span;
import java.util.List;
import java.util.function.BiFunction;

/** Contextual typing for collection literals and generic standard library calls. */
record CollectionCalls(
    Symbols symbols, Problems problems, BiFunction<Expression, Type, Type> check) {
  Type list(ListLiteral list, Type expected) {
    Type element = expected.name().equals("List") ? expected.arguments().getFirst() : UNKNOWN;
    if (list.elements().isEmpty() && element.equals(UNKNOWN)) {
      problems.error(E201_TYPE_ANNOTATION_NEEDED, list.span(), "Provide a type for the empty list");
      return UNKNOWN;
    }
    for (Expression item : list.elements()) {
      Type actual = check.apply(item, element);
      if (element.equals(UNKNOWN)) {
        element = actual;
      }
    }
    return listType(element);
  }

  private static Type listType(Type element) {
    return element.equals(UNKNOWN) ? UNKNOWN : new Type("List", List.of(element));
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

  private boolean isEmptyMap(Expression expr) {
    return empty(expr, "std.map");
  }

  private boolean isEmptySet(Expression expr) {
    return empty(expr, "std.set");
  }

  private boolean empty(Expression expr, String module) {
    while (expr instanceof Paren paren) {
      expr = paren.expression();
    }
    if (expr instanceof MapLiteral map) {
      return module.equals("std.map") && map.entries().isEmpty();
    }
    if (!(expr instanceof Call call) || !call.arguments().isEmpty()) {
      return false;
    }
    var path = Symbols.parts(call.callee());
    if (path.isEmpty() || path.size() > 2 || !path.getLast().value().equals("empty")) {
      return false;
    }
    var imported = symbols.imported(path.getFirst().value());
    return imported != null
        && imported.module().equals(module)
        && imported.qualified() == (path.size() == 2);
  }

  Type map(MapLiteral map, Type expected) {
    boolean hint = expected.name().equals("Map");
    Type keyType = hint ? expected.arguments().getFirst() : UNKNOWN;
    Type valueType = hint ? expected.arguments().getLast() : UNKNOWN;
    if (map.entries().isEmpty() && keyType.equals(UNKNOWN)) {
      problems.error(E201_TYPE_ANNOTATION_NEEDED, map.span(), "Provide a type for the empty map");
      return UNKNOWN;
    }
    for (MapLiteral.Entry entry : map.entries()) {
      Type key = check.apply(entry.key(), keyType);
      if (keyType.equals(UNKNOWN)) {
        keyType = key;
      }
      Type value = check.apply(entry.value(), valueType);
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

  private Type collection(Expression expr, Type hint, String name) {
    Type actual = check.apply(expr, hint);
    if (actual.name().equals(name)) {
      return actual;
    }
    if (hint.equals(UNKNOWN) && !actual.equals(UNKNOWN) && !actual.equals(Type.NEVER)) {
      String expected = name + (name.equals("Map") ? "[K, V]" : "[T]");
      problems.report(
          E202_TYPE_MISMATCH,
          expr.span(),
          "Expected " + expected + ", found " + actual,
          expected,
          actual.toString(),
          List.of());
    }
    return UNKNOWN;
  }

  Type listElement(Expression expr, Type hint) {
    Type list = collection(expr, hint, "List");
    return list.equals(UNKNOWN) ? UNKNOWN : list.arguments().getFirst();
  }

  Type listCall(
      Span span, List<Expression> args, Stdlib.Signature.ListGeneric kind, Type expected) {
    int arity =
        switch (kind) {
          case LEN, IS_EMPTY -> 1;
          case GET, PUSH, CONCAT, MAP, FILTER -> 2;
          case FOLD -> 3;
        };
    if (!problems.arity(span, arity, args.size())) {
      for (Expression arg : args) {
        if (!isEmptyList(arg)) {
          check.apply(arg, UNKNOWN);
        }
      }
      return UNKNOWN;
    }
    Expression xs = args.getFirst();
    if (kind == Stdlib.Signature.ListGeneric.LEN || kind == Stdlib.Signature.ListGeneric.IS_EMPTY) {
      listElement(xs, UNKNOWN);
      return kind == Stdlib.Signature.ListGeneric.LEN ? INT : BOOL;
    }
    if (kind == Stdlib.Signature.ListGeneric.MAP) {
      Type a = listElement(xs, UNKNOWN);
      Type expectedB = expected.name().equals("List") ? expected.arguments().getFirst() : UNKNOWN;
      Type fnHint = a.equals(UNKNOWN) ? UNKNOWN : Type.fn(false, List.of(a), expectedB);
      Type fnType = check.apply(args.get(1), fnHint);
      if (fnType.isPureFn() && fnType.paramCount() == 1) {
        return !expectedB.equals(UNKNOWN) ? expected : listType(fnType.returnType());
      }
      return UNKNOWN;
    }
    if (kind == Stdlib.Signature.ListGeneric.FILTER) {
      Type hint =
          expected.name().equals("List") && !expected.containsUnknown() ? expected : UNKNOWN;
      Type a = listElement(xs, hint);
      Type fnHint = a.equals(UNKNOWN) ? UNKNOWN : Type.fn(false, List.of(a), BOOL);
      check.apply(args.get(1), fnHint);
      return hint.equals(UNKNOWN) ? listType(a) : hint;
    }
    if (kind == Stdlib.Signature.ListGeneric.FOLD) {
      Type a = listElement(xs, UNKNOWN);
      Type b = check.apply(args.get(1), expected);
      Type fnHint =
          a.equals(UNKNOWN) || b.equals(UNKNOWN) ? UNKNOWN : Type.fn(false, List.of(b, a), b);
      check.apply(args.get(2), fnHint);
      return expected.equals(UNKNOWN) || expected.containsUnknown() ? b : expected;
    }

    Expression other = args.getLast();
    if (kind == Stdlib.Signature.ListGeneric.GET) {
      Type hint =
          expected.name().equals("Option") && !expected.containsUnknown()
              ? listType(expected.arguments().getFirst())
              : UNKNOWN;
      Type element = listElement(xs, hint);
      check.apply(other, INT);
      return hint.equals(UNKNOWN) ? Type.optionType(element) : expected;
    }

    boolean concat = kind == Stdlib.Signature.ListGeneric.CONCAT;
    Type hint = expected.name().equals("List") && !expected.containsUnknown() ? expected : UNKNOWN;
    // With no result type, push([], value) and concat([], ys) can infer T from the right.
    if (hint.equals(UNKNOWN) && isEmptyList(xs) && !(concat && isEmptyList(other))) {
      Type element = concat ? listElement(other, UNKNOWN) : check.apply(other, UNKNOWN);
      Type inferred = listType(element);
      if (!inferred.equals(UNKNOWN)) {
        check.apply(xs, inferred);
      }
      return inferred;
    }

    Type element = listElement(xs, hint);
    if (!concat) {
      check.apply(other, element);
    } else if (!element.equals(UNKNOWN) || !isEmptyList(other)) {
      listElement(other, listType(element));
    }
    return hint.equals(UNKNOWN) ? listType(element) : hint;
  }

  Type mapCall(Span span, List<Expression> args, Stdlib.Signature.MapGeneric kind, Type expected) {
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
          check.apply(arg, UNKNOWN);
        }
      }
      return UNKNOWN;
    }
    if (kind == Stdlib.Signature.MapGeneric.EMPTY) {
      if (!expected.name().equals("Map") || expected.containsUnknown()) {
        problems.error(E201_TYPE_ANNOTATION_NEEDED, span, "Provide a type for the empty map");
        return UNKNOWN;
      }
      return expected;
    }
    if (kind == Stdlib.Signature.MapGeneric.GET
        && expected.name().equals("Option")
        && isEmptyMap(args.getFirst())) {
      Type key = check.apply(args.get(1), UNKNOWN);
      if (!key.equals(UNKNOWN)) {
        if (!symbols.isHashable(key)) {
          problems.error(
              E210_NOT_HASHABLE, args.get(1).span(), "Type '" + key + "' is not Hashable");
        }
        check.apply(args.getFirst(), mapType(key, expected.arguments().getFirst()));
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
    Type map = collection(args.getFirst(), hint, "Map");
    Type key = map.name().equals("Map") ? map.arguments().getFirst() : UNKNOWN;
    Type value = map.name().equals("Map") ? map.arguments().getLast() : UNKNOWN;
    return switch (kind) {
      case LEN -> INT;
      case KEYS -> listType(key);
      case VALUES -> listType(value);
      case GET -> {
        check.apply(args.get(1), key);
        yield Type.optionType(value);
      }
      case REMOVE -> {
        check.apply(args.get(1), key);
        yield hint.equals(UNKNOWN) ? mapType(key, value) : hint;
      }
      case CONTAINS_KEY -> {
        check.apply(args.get(1), key);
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
      Type key = check.apply(keyExpr, UNKNOWN);
      Type value = check.apply(valueExpr, UNKNOWN);
      if (!key.equals(UNKNOWN) && !symbols.isHashable(key)) {
        problems.error(E210_NOT_HASHABLE, keyExpr.span(), "Type '" + key + "' is not Hashable");
      }
      Type map = mapType(key, value);
      if (!map.equals(UNKNOWN)) {
        check.apply(mapExpr, map);
      }
      return map;
    }
    Type map = collection(mapExpr, expectedMap, "Map");
    Type key = map.name().equals("Map") ? map.arguments().getFirst() : UNKNOWN;
    Type value = map.name().equals("Map") ? map.arguments().getLast() : UNKNOWN;
    check.apply(keyExpr, key);
    check.apply(valueExpr, value);
    return expectedMap.equals(UNKNOWN) ? mapType(key, value) : expectedMap;
  }

  Type setCall(Span span, List<Expression> args, Stdlib.Signature.SetGeneric kind, Type expected) {
    int arity =
        switch (kind) {
          case EMPTY -> 0;
          case OF, LEN, TO_LIST -> 1;
          case ADD, REMOVE, CONTAINS -> 2;
        };
    if (!problems.arity(span, arity, args.size())) {
      for (Expression arg : args) {
        if (!isEmptyMap(arg) && !isEmptyList(arg) && !isEmptySet(arg)) {
          check.apply(arg, UNKNOWN);
        }
      }
      return UNKNOWN;
    }
    if (kind == Stdlib.Signature.SetGeneric.EMPTY) {
      if (!expected.name().equals("Set") || expected.containsUnknown()) {
        problems.error(E201_TYPE_ANNOTATION_NEEDED, span, "Provide a type for the empty set");
        return UNKNOWN;
      }
      return expected;
    }
    if (kind == Stdlib.Signature.SetGeneric.OF) {
      Expression xs = args.getFirst();
      Type hint =
          expected.name().equals("Set") && !expected.containsUnknown()
              ? new Type("List", List.of(expected.arguments().getFirst()))
              : UNKNOWN;
      Type element = listElement(xs, hint);
      if (!element.equals(UNKNOWN) && !symbols.isHashable(element)) {
        problems.error(E210_NOT_HASHABLE, xs.span(), "Type '" + element + "' is not Hashable");
      }
      return !hint.equals(UNKNOWN) ? expected : setType(element);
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
      Type element = check.apply(valueExpr, UNKNOWN);
      if (!element.equals(UNKNOWN) && !symbols.isHashable(element)) {
        problems.error(
            E210_NOT_HASHABLE, valueExpr.span(), "Type '" + element + "' is not Hashable");
      }
      Type set = setType(element);
      if (!set.equals(UNKNOWN)) {
        check.apply(setExpr, set);
      }
      return set;
    }
    Type set = collection(setExpr, hint, "Set");
    Type element = set.name().equals("Set") ? set.arguments().getFirst() : UNKNOWN;
    return switch (kind) {
      case LEN -> INT;
      case TO_LIST -> listType(element);
      case CONTAINS -> {
        check.apply(args.get(1), element);
        yield BOOL;
      }
      case ADD, REMOVE -> {
        check.apply(args.get(1), element);
        yield hint.equals(UNKNOWN) ? setType(element) : hint;
      }
      case EMPTY, OF -> throw new IllegalStateException("Handled above");
    };
  }
}
