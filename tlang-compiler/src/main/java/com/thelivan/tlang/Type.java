package com.thelivan.tlang;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

record Type(String module, String name, List<Type> arguments) {
  static final String VAR_MODULE = "#";
  static final int MAX_FN_ARITY = 4;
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

  static Type var(String name) {
    return new Type(VAR_MODULE, name, List.of());
  }

  static Type fn(boolean io, List<Type> params, Type result) {
    var args = new ArrayList<Type>(params.size() + 1);
    args.addAll(params);
    args.add(result);
    return new Type(io ? "IoFn" : "Fn", args);
  }

  static Type optionType(Type element) {
    return element.equals(UNKNOWN) ? UNKNOWN : new Type("Option", List.of(element));
  }

  boolean isVar() {
    return module.equals(VAR_MODULE);
  }

  boolean isFunction() {
    return module.isEmpty() && (name.equals("Fn") || name.equals("IoFn")) && !arguments.isEmpty();
  }

  boolean isPureFn() {
    return module.isEmpty() && name.equals("Fn") && !arguments.isEmpty();
  }

  boolean isIoFn() {
    return module.isEmpty() && name.equals("IoFn") && !arguments.isEmpty();
  }

  int paramCount() {
    return arguments.size() - 1;
  }

  List<Type> paramTypes() {
    return arguments.subList(0, arguments.size() - 1);
  }

  Type returnType() {
    return arguments.getLast();
  }

  Type substitute(Map<String, Type> subst) {
    if (subst.isEmpty()) {
      return this;
    }
    if (isVar()) {
      return subst.getOrDefault(name, this);
    }
    if (arguments.isEmpty()) {
      return this;
    }
    return new Type(module, name, arguments.stream().map(a -> a.substitute(subst)).toList());
  }

  Type substituteUnknown(Map<String, Type> subst) {
    if (isVar()) {
      return subst.getOrDefault(name, UNKNOWN);
    }
    if (arguments.isEmpty()) {
      return this;
    }
    return new Type(module, name, arguments.stream().map(a -> a.substituteUnknown(subst)).toList());
  }

  boolean containsUnknown() {
    return equals(UNKNOWN) || arguments.stream().anyMatch(Type::containsUnknown);
  }

  boolean containsVar() {
    return isVar() || arguments.stream().anyMatch(Type::containsVar);
  }

  @Override
  public String toString() {
    if (isVar()) {
      return name;
    }
    if (isFunction()) {
      return name
          + paramTypes().stream().map(Type::toString).collect(Collectors.joining(", ", "(", ")"))
          + " -> "
          + returnType();
    }
    String display = module.isEmpty() ? name : module + "." + name;
    return arguments.isEmpty()
        ? display
        : display
            + arguments.stream().map(Type::toString).collect(Collectors.joining(", ", "[", "]"));
  }
}
