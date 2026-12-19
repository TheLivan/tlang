package com.thelivan.tlang;

import com.thelivan.tlang.ast.TypeRef;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

record Type(String module, String name, List<Type> arguments) {
  static final Type INT = new Type("Int");
  static final Type FLOAT = new Type("Float");
  static final Type BOOL = new Type("Bool");
  static final Type STR = new Type("Str");
  static final Type UNIT = new Type("Unit");
  static final Type UNKNOWN = new Type("<unknown>");
  static final Type NEVER = new Type("<never>");

  Type(String name) {
    this("", name, List.of());
  }

  Type(String name, List<Type> arguments) {
    this("", name, arguments);
  }

  Type {
    Objects.requireNonNull(module);
    Objects.requireNonNull(name);
    arguments = List.copyOf(arguments);
  }

  static Type from(TypeRef ref) {
    return new Type(ref.name().value(), ref.arguments().stream().map(Type::from).toList());
  }

  @Override
  public String toString() {
    return arguments.isEmpty()
        ? name
        : name + arguments.stream().map(Type::toString).collect(Collectors.joining(", ", "[", "]"));
  }
}
