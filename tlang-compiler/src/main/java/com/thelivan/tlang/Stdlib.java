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
      CONCAT,
      MAP,
      FILTER,
      FOLD
    }

    enum MapGeneric implements Signature {
      EMPTY,
      LEN,
      GET,
      PUT,
      REMOVE,
      CONTAINS_KEY,
      KEYS,
      VALUES
    }

    enum SetGeneric implements Signature {
      EMPTY,
      OF,
      ADD,
      REMOVE,
      CONTAINS,
      LEN,
      TO_LIST
    }
  }

  record Function(String module, String name, boolean io, Signature signature, String javaTarget) {}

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
    Type strResult = new Type("Result", List.of(STR, STR));
    add(modules, io("println", UNIT, STR));
    add(modules, io("print", UNIT, STR));
    add(modules, io("readLine", strResult));
    add(modules, io("readFile", strResult, STR));
    add(modules, io("writeFile", new Type("Result", List.of(UNIT, STR)), STR, STR));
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
    add(modules, list("map", Signature.ListGeneric.MAP));
    add(modules, list("filter", Signature.ListGeneric.FILTER));
    add(modules, list("fold", Signature.ListGeneric.FOLD));
    add(modules, pure("std.list", "sum", "tlang.std.StdList", INT, ints));
    add(modules, pure("std.list", "range", "tlang.std.StdList", ints, INT, INT));
    add(modules, map("empty", Signature.MapGeneric.EMPTY));
    add(modules, map("len", Signature.MapGeneric.LEN));
    add(modules, map("get", Signature.MapGeneric.GET));
    add(modules, map("put", Signature.MapGeneric.PUT));
    add(modules, map("remove", Signature.MapGeneric.REMOVE));
    add(modules, map("containsKey", Signature.MapGeneric.CONTAINS_KEY));
    add(modules, map("keys", Signature.MapGeneric.KEYS));
    add(modules, map("values", Signature.MapGeneric.VALUES));
    add(modules, set("empty", Signature.SetGeneric.EMPTY));
    add(modules, set("of", Signature.SetGeneric.OF));
    add(modules, set("add", Signature.SetGeneric.ADD));
    add(modules, set("remove", Signature.SetGeneric.REMOVE));
    add(modules, set("contains", Signature.SetGeneric.CONTAINS));
    add(modules, set("len", Signature.SetGeneric.LEN));
    add(modules, set("toList", Signature.SetGeneric.TO_LIST));
    add(modules, pure("std.math", "abs", "tlang.std.StdMath", INT, INT));
    add(modules, pure("std.math", "min", "tlang.std.StdMath", INT, INT, INT));
    add(modules, pure("std.math", "max", "tlang.std.StdMath", INT, INT, INT));
    add(modules, pure("std.math", "toFloat", "tlang.std.StdMath", FLOAT, INT));
    add(modules, pure("std.math", "toInt", "tlang.std.StdMath", INT, FLOAT));
    add(
        modules,
        pure(
            "std.math",
            "divSafe",
            "tlang.std.StdMath",
            new Type("Option", List.of(INT)),
            INT,
            INT));
    add(modules, pure("std.math", "wrappingAdd", "tlang.std.StdMath", INT, INT, INT));
    add(modules, pure("std.math", "wrappingSub", "tlang.std.StdMath", INT, INT, INT));
    add(modules, pure("std.math", "wrappingMul", "tlang.std.StdMath", INT, INT, INT));
    var frozen = new LinkedHashMap<String, Map<String, Function>>();
    modules.forEach((module, functions) -> frozen.put(module, Map.copyOf(functions)));
    return Map.copyOf(frozen);
  }

  private static void add(Map<String, Map<String, Function>> modules, Function function) {
    modules
        .computeIfAbsent(function.module(), ignored -> new LinkedHashMap<>())
        .put(function.name(), function);
  }

  private static Function io(String name, Type result, Type... params) {
    return new Function(
        "std.io",
        name,
        true,
        new Signature.Fixed(List.of(params), result),
        "tlang.std.StdIo." + name);
  }

  private static Function pure(
      String module, String name, String owner, Type result, Type... params) {
    return new Function(
        module, name, false, new Signature.Fixed(List.of(params), result), owner + "." + name);
  }

  private static Function list(String name, Signature.ListGeneric signature) {
    return new Function("std.list", name, false, signature, "tlang.std.StdList." + name);
  }

  private static Function map(String name, Signature.MapGeneric signature) {
    return new Function("std.map", name, false, signature, "tlang.std.StdMap." + name);
  }

  private static Function set(String name, Signature.SetGeneric signature) {
    return new Function("std.set", name, false, signature, "tlang.std.StdSet." + name);
  }
}
