package com.thelivan.tlang;

import static com.thelivan.tlang.Type.BOOL;
import static com.thelivan.tlang.Type.FLOAT;
import static com.thelivan.tlang.Type.INT;
import static com.thelivan.tlang.Type.STR;
import static com.thelivan.tlang.Type.UNIT;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Single registry of standard library modules, signatures and Java targets. */
final class Stdlib {
  sealed interface Signature {
    record Fixed(List<Type> parameters, Type result) implements Signature {}

    enum ListGeneric implements Signature {
      IS_EMPTY,
      LEN,
      GET,
      PUSH,
      CONCAT
    }
  }

  record Function(
      String module,
      String name,
      boolean io,
      Signature signature,
      String javaTarget,
      boolean voidReturn) {}

  private static final Map<String, Map<String, Function>> MODULES = build();

  private Stdlib() {}

  static boolean hasModule(String module) {
    return MODULES.containsKey(module);
  }

  static Optional<Function> lookup(String module, String name) {
    Map<String, Function> functions = MODULES.get(module);
    return functions == null ? Optional.empty() : Optional.ofNullable(functions.get(name));
  }

  static List<Function> all() {
    return MODULES.values().stream().flatMap(functions -> functions.values().stream()).toList();
  }

  private static Map<String, Map<String, Function>> build() {
    var modules = new LinkedHashMap<String, Map<String, Function>>();
    add(
        modules,
        new Function(
            "std.io",
            "println",
            true,
            new Signature.Fixed(List.of(STR), UNIT),
            "java.lang.System.out.println",
            true));
    Type strings = new Type("List", List.of(STR));
    Type ints = new Type("List", List.of(INT));
    add(modules, pure("std.str", "len", "tlang.std.StdStr", INT, STR));
    add(modules, pure("std.str", "isEmpty", "tlang.std.StdStr", BOOL, STR));
    add(modules, pure("std.str", "trim", "tlang.std.StdStr", STR, STR));
    add(modules, pure("std.str", "split", "tlang.std.StdStr", strings, STR, STR));
    add(modules, pure("std.str", "join", "tlang.std.StdStr", STR, strings, STR));
    add(modules, pure("std.str", "startsWith", "tlang.std.StdStr", BOOL, STR, STR));
    add(modules, pure("std.str", "endsWith", "tlang.std.StdStr", BOOL, STR, STR));
    add(modules, pure("std.str", "contains", "tlang.std.StdStr", BOOL, STR, STR));
    add(
        modules,
        pure(
            "std.str", "parseInt", "tlang.std.StdStr", new Type("Result", List.of(INT, STR)), STR));
    add(
        modules,
        pure(
            "std.str",
            "parseFloat",
            "tlang.std.StdStr",
            new Type("Result", List.of(FLOAT, STR)),
            STR));
    add(modules, pure("std.str", "fromInt", "tlang.std.StdStr", STR, INT));
    add(modules, pure("std.str", "fromFloat", "tlang.std.StdStr", STR, FLOAT));
    add(modules, list("isEmpty", Signature.ListGeneric.IS_EMPTY));
    add(modules, list("len", Signature.ListGeneric.LEN));
    add(modules, list("get", Signature.ListGeneric.GET));
    add(modules, list("push", Signature.ListGeneric.PUSH));
    add(modules, list("concat", Signature.ListGeneric.CONCAT));
    add(modules, pure("std.list", "sum", "tlang.std.StdList", INT, ints));
    add(modules, pure("std.list", "range", "tlang.std.StdList", ints, INT, INT));
    var frozen = new LinkedHashMap<String, Map<String, Function>>();
    modules.forEach((module, functions) -> frozen.put(module, Map.copyOf(functions)));
    return Map.copyOf(frozen);
  }

  private static void add(Map<String, Map<String, Function>> modules, Function function) {
    modules
        .computeIfAbsent(function.module(), ignored -> new LinkedHashMap<>())
        .put(function.name(), function);
  }

  private static Function pure(
      String module, String name, String owner, Type result, Type... params) {
    return new Function(
        module,
        name,
        false,
        new Signature.Fixed(List.of(params), result),
        owner + "." + name,
        false);
  }

  private static Function list(String name, Signature.ListGeneric signature) {
    return new Function("std.list", name, false, signature, "tlang.std.StdList." + name, false);
  }
}
