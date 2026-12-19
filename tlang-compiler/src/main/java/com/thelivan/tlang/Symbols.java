package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E210_NOT_HASHABLE;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.Declaration.Function;
import com.thelivan.tlang.ast.Declaration.Struct;
import com.thelivan.tlang.ast.Declaration.Sum;
import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.Member;
import com.thelivan.tlang.ast.Name;
import com.thelivan.tlang.ast.Parameter;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.ast.TypeRef;
import com.thelivan.tlang.ast.Variant;
import com.thelivan.tlang.lexer.Token;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Symbols {
  private final Problems problems;
  final Map<String, Declaration> declarations = new LinkedHashMap<>();
  private final Map<String, Integer> arities =
      new LinkedHashMap<>(
          Map.of(
              "Int", 0, "Str", 0, "Unit", 0, "Float", 0, "Bool", 0, "Option", 1, "Result", 2,
              "List", 1, "Map", 2, "Set", 1));

  Symbols(SourceModule module, Problems problems) {
    this.problems = problems;
    if (problems.bag().hasErrors()) {
      return;
    }
    for (Declaration decl : module.declarations()) {
      String name = decl.name().value();
      if (arities.containsKey(name) || declarations.putIfAbsent(name, decl) != null) {
        duplicate(decl.name());
      } else if (!(decl instanceof Function)) {
        arities.put(name, 0);
      }
    }
    for (Declaration decl : declarations.values()) {
      switch (decl) {
        case Struct s -> parameters(s.fields());
        case Sum s -> {
          if (s.variants().isEmpty()) {
            problems.error(
                E004_SYNTAX_ERROR, s.name().span(), "An enum needs at least one variant");
          }
          var seen = new HashSet<String>();
          for (Variant v : s.variants()) {
            if (!seen.add(v.name().value()) || v.name().value().equals(s.name().value())) {
              duplicate(v.name());
            }
            parameters(v.fields());
          }
        }
        case Function f -> {
          parameters(f.parameters());
          validate(f.result());
        }
      }
    }
  }

  private void parameters(List<Parameter> params) {
    var seen = new HashSet<String>();
    for (Parameter p : params) {
      if (!seen.add(p.name().value())) {
        duplicate(p.name());
      }
      validate(p.type());
    }
  }

  private void duplicate(Token name) {
    problems.error(
        E104_DUPLICATE_DECLARATION, name.span(), "Duplicate declaration '" + name.value() + "'");
  }

  boolean validate(TypeRef ref) {
    boolean valid = true;
    String name = ref.name().value();
    if (!arities.containsKey(name)) {
      problems.unknown(ref.name(), arities.keySet());
      valid = false;
    } else {
      valid = problems.arity(ref.name().span(), arities.get(name), ref.arguments().size());
    }
    for (TypeRef argument : ref.arguments()) {
      valid &= validate(argument);
    }
    if (valid && (name.equals("Map") || name.equals("Set"))) {
      Type key = Type.from(ref.arguments().getFirst());
      if (!isHashable(key)) {
        problems.error(
            E210_NOT_HASHABLE,
            ref.arguments().getFirst().name().span(),
            "Type '" + key + "' is not Hashable");
      }
    }
    return valid;
  }

  boolean isHashable(Type type) {
    return isHashable(type, new HashSet<>());
  }

  private boolean isHashable(Type type, Set<String> visiting) {
    if (type.equals(Type.UNKNOWN) || type.equals(Type.NEVER)) {
      return true;
    }
    return switch (type.name()) {
      case "Float", "Map" -> false;
      case "Int", "Bool", "Str", "Unit" -> true;
      case "Option", "List", "Set" -> isHashable(type.arguments().getFirst(), visiting);
      case "Result" ->
          isHashable(type.arguments().getFirst(), visiting)
              && isHashable(type.arguments().getLast(), visiting);
      default -> {
        if (!visiting.add(type.name())) {
          yield true;
        }
        boolean result =
            switch (declarations.get(type.name())) {
              case Struct s ->
                  s.fields().stream().allMatch(f -> isHashable(Type.from(f.type()), visiting));
              case Sum s ->
                  s.variants().stream()
                      .flatMap(v -> v.fields().stream())
                      .allMatch(f -> isHashable(Type.from(f.type()), visiting));
              case null, default -> true;
            };
        visiting.remove(type.name());
        yield result;
      }
    };
  }

  // A variant's payload types are concrete once the subject of a match is known.
  Map<String, List<Type>> variants(Type type) {
    var result = new LinkedHashMap<String, List<Type>>();
    switch (type.name()) {
      case "Option" -> {
        result.put("Some", type.arguments());
        result.put("None", List.of());
      }
      case "Result" -> {
        result.put("Ok", List.of(type.arguments().getFirst()));
        result.put("Err", List.of(type.arguments().getLast()));
      }
      default -> {
        if (declarations.get(type.name()) instanceof Sum sum) {
          for (Variant variant : sum.variants()) {
            result.put(type.name() + "." + variant.name().value(), types(variant.fields()));
          }
        }
      }
    }
    return result;
  }

  static List<Type> types(List<Parameter> params) {
    return params.stream().map(p -> Type.from(p.type())).toList();
  }

  static String path(Expression expr) {
    return switch (expr) {
      case Name n -> n.identifier().value();
      case Member m when m.target() instanceof Name n ->
          n.identifier().value() + "." + m.name().value();
      default -> "";
    };
  }
}
