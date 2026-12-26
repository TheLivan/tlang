package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E102_UNKNOWN_MODULE;
import static com.thelivan.tlang.diag.ErrorCode.E103_PRIVATE_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static com.thelivan.tlang.diag.ErrorCode.E108_UNUSED_IMPORT;
import static com.thelivan.tlang.diag.ErrorCode.E210_NOT_HASHABLE;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.Declaration.Const;
import com.thelivan.tlang.ast.Declaration.Function;
import com.thelivan.tlang.ast.Declaration.Struct;
import com.thelivan.tlang.ast.Declaration.Sum;
import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.ImportDecl;
import com.thelivan.tlang.ast.Member;
import com.thelivan.tlang.ast.Name;
import com.thelivan.tlang.ast.Parameter;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.ast.TypeRef;
import com.thelivan.tlang.ast.Variant;
import com.thelivan.tlang.lexer.Token;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Symbols {
  record Imported(String module, boolean qualified, Token token) {}

  private record PendingKey(TypeRef ref, Set<String> typeParams, Declaration owner) {}

  private record PendingType(TypeRef ref, Set<String> typeParams, Declaration owner) {}

  private static final Map<String, Integer> BUILTINS =
      Map.of(
          "Int", 0, "Str", 0, "Unit", 0, "Float", 0, "Bool", 0, "Option", 1, "Result", 2, "List", 1,
          "Map", 2, "Set", 1);

  final Problems problems;
  private final SourceModule source;
  private final List<PendingKey> pendingKeys = new ArrayList<>();
  private final List<PendingType> pendingTypes = new ArrayList<>();
  private final Map<Declaration, List<Type>> declarationKeys = new IdentityHashMap<>();
  final Map<Function, Set<String>> equatableParams = new IdentityHashMap<>();
  final Map<Function, Set<String>> hashableParams = new IdentityHashMap<>();
  private Declaration validatingDecl;
  Function checkingFunction;
  final String module;
  final Map<String, Declaration> declarations = new LinkedHashMap<>();
  final Map<String, Symbols> project;
  private final Map<String, Integer> arities = new LinkedHashMap<>(BUILTINS);
  private final Map<String, Imported> imports = new LinkedHashMap<>();
  private final Set<String> usedImports = new HashSet<>();
  private final Set<String> brokenImports = new HashSet<>();

  Symbols(SourceModule module, Problems problems) {
    this(module, problems, Map.of());
    if (!problems.bag().hasErrors()) {
      link(List.of(this));
    }
  }

  Symbols(SourceModule module, Problems problems, Map<String, Symbols> project) {
    this.source = module;
    this.module = module.name();
    this.problems = problems;
    this.project = project;
    if (!problems.bag().hasErrors()) {
      register(module);
    }
  }

  private void register(SourceModule module) {
    for (Declaration decl : module.declarations()) {
      String name = decl.name().value();
      if (arities.containsKey(name)
          || name.equals("Fn")
          || name.equals("IoFn")
          || declarations.putIfAbsent(name, decl) != null) {
        duplicate(decl.name());
      } else if (decl instanceof Struct s) {
        arities.put(name, s.typeParams().size());
      } else if (decl instanceof Sum s) {
        arities.put(name, s.typeParams().size());
      }
    }
  }

  static boolean link(Collection<Symbols> modules) {
    modules.forEach(Symbols::resolveImports);
    modules.forEach(Symbols::validateDeclarations);
    // A key can contain fields from any imported module. Check their arities first.
    if (modules.stream().anyMatch(symbols -> symbols.problems.bag().hasErrors())) {
      return false;
    }
    modules.forEach(Symbols::checkKeys);
    modules.forEach(Symbols::checkInstantiatedKeys);
    return modules.stream().noneMatch(symbols -> symbols.problems.bag().hasErrors());
  }

  private void resolveImports() {
    for (ImportDecl imp : source.imports()) {
      String target = imp.module().value();
      boolean std = Stdlib.hasModule(target);
      Symbols other = project.get(target);
      if (!std && other == null) {
        problems.error(E102_UNKNOWN_MODULE, imp.module().span(), "Unknown module '" + target + "'");
        continue;
      }
      if (module.contains(".") && !target.contains(".")) {
        problems.error(
            E102_UNKNOWN_MODULE,
            imp.module().span(),
            "Cannot import '" + target + "' from the Java default package into a named package");
        continue;
      }
      if (imp.qualified()) {
        String alias = imp.alias();
        if (!claim(alias)) {
          problems.error(
              E104_DUPLICATE_DECLARATION, imp.module().span(), "Duplicate import '" + target + "'");
          continue;
        }
        imports.put(alias, new Imported(target, true, imp.module()));
        continue;
      }
      for (Token symbol : imp.names()) {
        String name = symbol.value();
        if (!claim(name)) {
          problems.error(
              E104_DUPLICATE_DECLARATION, symbol.span(), "Duplicate declaration '" + name + "'");
          continue;
        }
        if (std) {
          if (Stdlib.lookup(target, name).isPresent()) {
            imports.put(name, new Imported(target, false, symbol));
          } else {
            problems.unknown(symbol, List.of());
          }
        } else {
          Declaration decl = other.declarations.get(name);
          if (decl == null) {
            problems.unknown(symbol, other.declarations.keySet());
          } else {
            if (!decl.exported()) {
              problems.error(
                  E103_PRIVATE_SYMBOL,
                  symbol.span(),
                  "Symbol '" + name + "' is private to module '" + target + "'");
              brokenImports.add(name);
            }
            imports.put(name, new Imported(target, false, symbol));
          }
        }
      }
    }
  }

  private boolean claim(String name) {
    return !declarations.containsKey(name) && !imports.containsKey(name);
  }

  private void validateDeclarations() {
    for (Declaration decl : declarations.values()) {
      validatingDecl = decl;
      switch (decl) {
        case Struct s -> {
          Set<String> tparams = validateTypeParams(s.typeParams());
          parameters(s.fields(), s.exported(), tparams);
        }
        case Sum s -> {
          Set<String> tparams = validateTypeParams(s.typeParams());
          if (s.variants().isEmpty()) {
            problems.error(
                E004_SYNTAX_ERROR, s.name().span(), "An enum needs at least one variant");
          }
          var seen = new HashSet<String>();
          for (Variant v : s.variants()) {
            if (!seen.add(v.name().value()) || v.name().value().equals(s.name().value())) {
              duplicate(v.name());
            }
            parameters(v.fields(), s.exported(), tparams);
          }
        }
        case Function f -> {
          Set<String> tparams = validateTypeParams(f.typeParams());
          parameters(f.parameters(), f.exported(), tparams);
          validate(f.result(), f.exported(), tparams);
        }
        case Const c -> validate(c.type(), c.exported(), Set.of());
      }
      validatingDecl = null;
    }
  }

  private Set<String> validateTypeParams(List<Token> typeParams) {
    var seen = new LinkedHashSet<String>();
    for (Token param : typeParams) {
      String name = param.value();
      if (BUILTINS.containsKey(name) || name.equals("Fn") || name.equals("IoFn")) {
        problems.error(
            E104_DUPLICATE_DECLARATION,
            param.span(),
            "Type parameter '" + name + "' cannot shadow built-in type '" + name + "'");
      } else if (!seen.add(name)) {
        duplicate(param);
      }
    }
    return seen;
  }

  private void parameters(List<Parameter> params, boolean exported, Set<String> typeParams) {
    var seen = new HashSet<String>();
    for (Parameter p : params) {
      if (!seen.add(p.name().value())) {
        duplicate(p.name());
      }
      validate(p.type(), exported, typeParams);
    }
  }

  private void duplicate(Token name) {
    problems.error(
        E104_DUPLICATE_DECLARATION, name.span(), "Duplicate declaration '" + name.value() + "'");
  }

  boolean validate(TypeRef ref) {
    return validate(ref, Set.of());
  }

  boolean validate(TypeRef ref, Set<String> typeParams) {
    boolean valid = validate(ref, false, typeParams);
    checkKeys();
    checkInstantiatedKeys();
    return valid;
  }

  private boolean validate(TypeRef ref, boolean exported, Set<String> typeParams) {
    boolean valid = true;
    String name = ref.name().value();
    Token nameToken = ref.name();
    if (ref.qualifier().isPresent()) {
      Token qualifier = ref.qualifier().get();
      Imported imp = imports.get(qualifier.value());
      if (imp == null || !imp.qualified()) {
        problems.unknown(qualifier, imports.keySet());
        valid = false;
      } else {
        usedImports.add(qualifier.value());
        String targetName = imp.module();
        Symbols target = project.get(targetName);
        if (target == null) {
          problems.unknown(nameToken, List.of());
          valid = false;
        } else {
          Declaration decl = target.declarations.get(name);
          if (decl == null) {
            problems.unknown(nameToken, target.typeNames());
            valid = false;
          } else if (!decl.exported()) {
            reportPrivate(nameToken, targetName);
            valid = false;
          } else if (decl instanceof Struct || decl instanceof Sum) {
            valid =
                problems.arity(
                    nameToken.span(), target.arities.getOrDefault(name, 0), ref.arguments().size());
          } else {
            problems.unknown(nameToken, target.typeNames());
            valid = false;
          }
        }
      }
    } else if (typeParams.contains(name)) {
      valid = problems.arity(nameToken.span(), 0, ref.arguments().size());
    } else if (name.equals("Fn") || name.equals("IoFn")) {
      int params = ref.arguments().size() - 1;
      if (params < 0 || params > Type.MAX_FN_ARITY) {
        problems.error(
            E004_SYNTAX_ERROR,
            nameToken.span(),
            "Function type supports at most " + Type.MAX_FN_ARITY + " parameters");
        valid = false;
      }
    } else {
      Declaration own = declarations.get(name);
      Imported imported = imports.get(name);
      if (own instanceof Struct || own instanceof Sum) {
        valid = problems.arity(nameToken.span(), arities.get(name), ref.arguments().size());
        if (exported && !own.exported()) {
          problems.error(
              E103_PRIVATE_SYMBOL,
              nameToken.span(),
              "Public declaration exposes private type '" + name + "'");
          valid = false;
        }
      } else if (imported != null && !imported.qualified()) {
        usedImports.add(name);
        Symbols target = project.get(imported.module());
        if (target != null
            && (target.declarations.get(name) instanceof Struct
                || target.declarations.get(name) instanceof Sum)) {
          valid =
              problems.arity(
                  nameToken.span(), target.arities.getOrDefault(name, 0), ref.arguments().size());
        } else {
          problems.unknown(nameToken, target == null ? List.of() : target.typeNames());
          valid = false;
        }
      } else if (BUILTINS.containsKey(name)) {
        valid = problems.arity(nameToken.span(), BUILTINS.get(name), ref.arguments().size());
      } else {
        problems.unknown(nameToken, typeNames());
        valid = false;
      }
    }
    for (TypeRef argument : ref.arguments()) {
      valid &= validate(argument, exported, typeParams);
    }
    if (valid && ref.qualifier().isEmpty() && (name.equals("Map") || name.equals("Set"))) {
      pendingKeys.add(new PendingKey(ref.arguments().getFirst(), typeParams, validatingDecl));
    } else if (valid
        && !ref.arguments().isEmpty()
        && !BUILTINS.containsKey(name)
        && !name.equals("Fn")
        && !name.equals("IoFn")) {
      pendingTypes.add(new PendingType(ref, typeParams, validatingDecl));
    }
    return valid;
  }

  private void checkInstantiatedKeys() {
    for (PendingType pending : pendingTypes) {
      Type resolved = type(pending.ref(), pending.typeParams());
      Symbols owner = of(resolved.module());
      Declaration decl = owner.declarations.get(resolved.name());
      if (decl == null) {
        continue;
      }
      List<Token> declParams =
          switch (decl) {
            case Struct s -> s.typeParams();
            case Sum s -> s.typeParams();
            default -> List.of();
          };
      if (declParams.isEmpty()) {
        continue;
      }
      Map<String, Type> subst = substitution(declParams, resolved.arguments());
      for (Type key : owner.declarationKeys(decl)) {
        Type concreteKey = key.substitute(subst);
        if (concreteKey.containsVar()) {
          if (pending.owner() instanceof Function f) {
            collectVars(
                concreteKey, hashableParams.computeIfAbsent(f, ignored -> new LinkedHashSet<>()));
          }
        } else if (!isHashable(concreteKey)) {
          problems.error(
              E210_NOT_HASHABLE,
              pending.ref().name().span(),
              "Type '" + concreteKey + "' is not Hashable");
        }
      }
    }
    pendingTypes.clear();
  }

  private void checkKeys() {
    for (PendingKey pending : pendingKeys) {
      Type key = type(pending.ref(), pending.typeParams());
      if (key.containsVar()) {
        if (pending.owner() instanceof Function f) {
          collectVars(key, hashableParams.computeIfAbsent(f, ignored -> new LinkedHashSet<>()));
        } else if (pending.owner() != null) {
          declarationKeys.computeIfAbsent(pending.owner(), ignored -> new ArrayList<>()).add(key);
        }
      } else if (!isHashable(key)) {
        problems.error(
            E210_NOT_HASHABLE, pending.ref().name().span(), "Type '" + key + "' is not Hashable");
      }
    }
    pendingKeys.clear();
  }

  static void collectVars(Type type, Set<String> out) {
    if (type.isVar()) {
      out.add(type.name());
    } else {
      for (Type arg : type.arguments()) {
        collectVars(arg, out);
      }
    }
  }

  List<Type> declarationKeys(Declaration decl) {
    return declarationKeys.getOrDefault(decl, List.of());
  }

  Type type(TypeRef ref) {
    return type(ref, Set.of());
  }

  Type type(TypeRef ref, Set<String> typeParams) {
    List<Type> args = ref.arguments().stream().map(a -> type(a, typeParams)).toList();
    String name = ref.name().value();
    if (ref.qualifier().isPresent()) {
      Imported imp = imports.get(ref.qualifier().get().value());
      if (imp != null && imp.qualified()) {
        return new Type(imp.module(), name, args);
      }
      return new Type("", name, args);
    }
    if (typeParams.contains(name)) {
      return Type.var(name);
    }
    if (BUILTINS.containsKey(name) || name.equals("Fn") || name.equals("IoFn")) {
      return new Type("", name, args);
    }
    Declaration own = declarations.get(name);
    if (own instanceof Struct || own instanceof Sum) {
      return new Type(module, name, args);
    }
    Imported imported = imports.get(name);
    if (imported != null && !imported.qualified()) {
      Symbols target = project.get(imported.module());
      if (target != null
          && (target.declarations.get(name) instanceof Struct
              || target.declarations.get(name) instanceof Sum)) {
        return new Type(imported.module(), name, args);
      }
    }
    return new Type("", name, args);
  }

  Symbols of(String moduleName) {
    Symbols target = project.get(moduleName);
    return target != null ? target : this;
  }

  Imported imported(String name) {
    return imports.get(name);
  }

  void useImport(String name) {
    usedImports.add(name);
  }

  void reportPrivate(Token token, String targetModule) {
    problems.error(
        E103_PRIVATE_SYMBOL,
        token.span(),
        "Symbol '" + token.value() + "' is private to module '" + targetModule + "'");
  }

  void checkUnusedImports() {
    for (var entry : imports.entrySet()) {
      if (!usedImports.contains(entry.getKey()) && !brokenImports.contains(entry.getKey())) {
        Token token = entry.getValue().token();
        problems.error(E108_UNUSED_IMPORT, token.span(), "Unused import '" + token.value() + "'");
      }
    }
  }

  private Set<String> typeNames() {
    var names = new LinkedHashSet<String>(arities.keySet());
    for (var entry : imports.entrySet()) {
      Imported imp = entry.getValue();
      if (!imp.qualified()) {
        Symbols target = project.get(imp.module());
        if (target != null
            && (target.declarations.get(entry.getKey()) instanceof Struct
                || target.declarations.get(entry.getKey()) instanceof Sum)) {
          names.add(entry.getKey());
        }
      }
    }
    return names;
  }

  boolean isHashable(Type type) {
    if (checkingFunction != null && type.containsVar()) {
      collectVars(
          type, hashableParams.computeIfAbsent(checkingFunction, ignored -> new LinkedHashSet<>()));
      return true;
    }
    return isHashable(type, new HashSet<>());
  }

  private boolean isHashable(Type type, Set<String> visiting) {
    if (type.equals(Type.UNKNOWN) || type.equals(Type.NEVER)) {
      return true;
    }
    if (type.isVar()) {
      return false;
    }
    return switch (type.name()) {
      case "Float", "Map", "Fn", "IoFn" -> false;
      case "Int", "Bool", "Str", "Unit" -> true;
      case "Option", "List", "Set" -> isHashable(type.arguments().getFirst(), visiting);
      case "Result" ->
          isHashable(type.arguments().getFirst(), visiting)
              && isHashable(type.arguments().getLast(), visiting);
      default -> {
        String key = type.toString();
        if (!visiting.add(key)) {
          yield true;
        }
        Symbols owner = of(type.module());
        boolean result =
            switch (owner.declarations.get(type.name())) {
              case Struct s -> {
                var tparams = typeParamNames(s.typeParams());
                var subst = substitution(s.typeParams(), type.arguments());
                yield s.fields().stream()
                    .allMatch(
                        f -> isHashable(owner.type(f.type(), tparams).substitute(subst), visiting));
              }
              case Sum s -> {
                var tparams = typeParamNames(s.typeParams());
                var subst = substitution(s.typeParams(), type.arguments());
                yield s.variants().stream()
                    .flatMap(v -> v.fields().stream())
                    .allMatch(
                        f -> isHashable(owner.type(f.type(), tparams).substitute(subst), visiting));
              }
              case null, default -> true;
            };
        visiting.remove(key);
        yield result;
      }
    };
  }

  boolean isEquatable(Type type) {
    return isEquatable(type, new HashSet<>());
  }

  private boolean isEquatable(Type type, Set<String> visiting) {
    if (type.equals(Type.UNKNOWN) || type.equals(Type.NEVER) || type.isVar()) {
      return true;
    }
    if (type.isFunction()) {
      return false;
    }
    return switch (type.name()) {
      case "Int", "Float", "Bool", "Str", "Unit" -> true;
      case "Option", "List", "Set", "Result", "Map" ->
          type.arguments().stream().allMatch(arg -> isEquatable(arg, visiting));
      default -> {
        String key = type.toString();
        if (!visiting.add(key)) {
          yield true;
        }
        Symbols owner = of(type.module());
        boolean result =
            switch (owner.declarations.get(type.name())) {
              case Struct s -> {
                var tparams = typeParamNames(s.typeParams());
                var subst = substitution(s.typeParams(), type.arguments());
                yield s.fields().stream()
                    .allMatch(
                        f ->
                            isEquatable(owner.type(f.type(), tparams).substitute(subst), visiting));
              }
              case Sum s -> {
                var tparams = typeParamNames(s.typeParams());
                var subst = substitution(s.typeParams(), type.arguments());
                yield s.variants().stream()
                    .flatMap(v -> v.fields().stream())
                    .allMatch(
                        f ->
                            isEquatable(owner.type(f.type(), tparams).substitute(subst), visiting));
              }
              case null, default -> true;
            };
        visiting.remove(key);
        yield result;
      }
    };
  }

  static Set<String> typeParamNames(List<Token> typeParams) {
    if (typeParams.isEmpty()) {
      return Set.of();
    }
    var names = new LinkedHashSet<String>(typeParams.size());
    for (Token param : typeParams) {
      names.add(param.value());
    }
    return names;
  }

  static Map<String, Type> substitution(List<Token> typeParams, List<Type> typeArgs) {
    if (typeParams.isEmpty() || typeParams.size() != typeArgs.size()) {
      return Map.of();
    }
    var subst = new LinkedHashMap<String, Type>(typeParams.size());
    for (int i = 0; i < typeParams.size(); i++) {
      subst.put(typeParams.get(i).value(), typeArgs.get(i));
    }
    return subst;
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
        Symbols owner = of(type.module());
        if (owner.declarations.get(type.name()) instanceof Sum sum) {
          var tparams = typeParamNames(sum.typeParams());
          var subst = substitution(sum.typeParams(), type.arguments());
          for (Variant variant : sum.variants()) {
            List<Type> fieldTypes =
                variant.fields().stream()
                    .map(f -> owner.type(f.type(), tparams).substitute(subst))
                    .toList();
            result.put(type.name() + "." + variant.name().value(), fieldTypes);
          }
        }
      }
    }
    return result;
  }

  List<Type> types(List<Parameter> params) {
    return types(params, Set.of());
  }

  List<Type> types(List<Parameter> params, Set<String> typeParams) {
    return params.stream().map(p -> type(p.type(), typeParams)).toList();
  }

  static String path(Expression expr) {
    return String.join(".", parts(expr).stream().map(Token::value).toList());
  }

  static List<Token> parts(Expression expr) {
    var parts = new ArrayList<Token>();
    Expression node = expr;
    while (node instanceof Member member) {
      parts.add(member.name());
      node = member.target();
    }
    if (!(node instanceof Name name)) {
      return List.of();
    }
    parts.add(name.identifier());
    Collections.reverse(parts);
    return parts;
  }
}
