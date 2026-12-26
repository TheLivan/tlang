package com.thelivan.tlang;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.Expression;
import java.util.List;
import java.util.Map;

/** Type and symbol resolution results produced by {@link Checker} for code generation. */
record Checked(
    Map<Expression, Type> types,
    Map<Expression, Target> targets,
    List<Declaration.Const> constants) {
  sealed interface Target {
    record Local(String name, boolean mutable) implements Target {}

    record Field(String name) implements Target {}

    record Function(String module, String name, List<Type> typeArgs) implements Target {
      Function(String module, String name) {
        this(module, name, List.of());
      }
    }

    record FunctionRef(String module, String name) implements Target {}

    record StdRef(Stdlib.Function function) implements Target {}

    record Invoke() implements Target {}

    record Const(String module, String name) implements Target {}

    record Std(Stdlib.Function function) implements Target {}

    record Variant(Type owner, String name) implements Target {}

    record Record(String module, Declaration.Struct declaration) implements Target {}

    record Panic() implements Target {}
  }

  static Checked empty() {
    return new Checked(Map.of(), Map.of(), List.of());
  }

  Type type(Expression expr) {
    Type type = types.get(expr);
    if (type == null) {
      throw new IllegalStateException("Missing type for " + expr);
    }
    return type;
  }

  Target target(Expression expr) {
    Target target = targets.get(expr);
    if (target == null) {
      throw new IllegalStateException("Missing target for " + expr);
    }
    return target;
  }
}
