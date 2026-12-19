package com.thelivan.tlang;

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
import com.thelivan.tlang.ast.ErrorExpression;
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
import com.thelivan.tlang.ast.Variant;
import com.thelivan.tlang.ast.WhileLoop;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import javax.lang.model.SourceVersion;

/** Lowers checked expressions in evaluation order so ? can return from the enclosing method. */
final class JavaEmitter {
  record Output(String className, String source, String lineMap, boolean runnable) {}

  private record Emitted(String value, boolean diverged) {}

  private final Checked checked;
  private final Symbols symbols;
  private String currentModule = "";
  private final StringBuilder code = new StringBuilder();
  private final StringBuilder lines =
      new StringBuilder("javaLine\tjavaCol\tstartLine\tstartCol\tendLine\tendCol\n");
  private int indent;
  private int lineNumber;
  private int nextLocal;

  JavaEmitter(Checked checked, Symbols symbols) {
    this.checked = checked;
    this.symbols = symbols;
  }

  Output emit(SourceModule module) {
    currentModule = module.name();
    String name = qualified(module.name());
    int dot = name.lastIndexOf('.');
    if (dot >= 0) {
      line("package " + name.substring(0, dot) + ";");
    }
    String simple = name.substring(dot + 1);
    line("public final class " + simple + " {");
    indent++;
    line("private " + simple + "() {}");
    var constants = new ArrayList<Declaration.Const>();
    for (Declaration decl : module.declarations()) {
      line("");
      String access = decl.exported() ? "public " : "private ";
      switch (decl) {
        case Struct s -> record(access, s.name(), s.fields(), "");
        case Sum s -> {
          String sum = s.name().value();
          line(s.name().span(), access + "sealed interface " + sum + " {");
          indent++;
          for (Variant v : s.variants()) {
            record("public ", v.name(), v.fields(), " implements " + sum);
          }
          indent--;
          line("}");
        }
        case Function f -> {
          line(
              f.name().span(),
              access
                  + "static "
                  + java(symbols.type(f.result()))
                  + " "
                  + id(f.name())
                  + "("
                  + parameters(f.parameters())
                  + ") {");
          indent++;
          for (Parameter param : f.parameters()) {
            guard(param);
          }
          Emitted body = block(f.body());
          if (!body.diverged()) {
            line(f.body().span(), "return " + body.value() + ";");
          }
          indent--;
          line("}");
        }
        case Declaration.Const c -> {
          constants.add(c);
          line(
              c.span(),
              access + "static final " + java(symbols.type(c.type())) + " " + id(c.name()) + ";");
        }
      }
    }
    if (!constants.isEmpty()) {
      line("");
      line("static {");
      indent++;
      for (Declaration.Const c : orderedConstants(constants)) {
        String value = expression(c.value());
        line(c.span(), id(c.name()) + " = " + value + ";");
      }
      indent--;
      line("}");
    }
    boolean runnable =
        module.declarations().stream()
            .anyMatch(
                decl ->
                    decl instanceof Function main
                        && main.name().value().equals("main")
                        && main.parameters().isEmpty()
                        && symbols.type(main.result()).equals(Type.UNIT));
    if (runnable) {
      line("");
      line("public static void main(java.lang.String[] args) { main(); }");
    }
    indent--;
    line("}");
    return new Output(name, code.toString(), lines.toString(), runnable);
  }

  private void record(String access, Token name, List<Parameter> fields, String suffix) {
    String signature = access + "record " + id(name) + "(" + parameters(fields) + ")" + suffix;
    if (fields.stream().noneMatch(p -> reference(symbols.type(p.type())))) {
      line(name.span(), signature + " {}");
      return;
    }
    line(name.span(), signature + " {");
    indent++;
    line(access + id(name) + " {");
    indent++;
    fields.forEach(this::guard);
    indent--;
    line("}");
    indent--;
    line("}");
  }

  private void guard(Parameter param) {
    if (reference(symbols.type(param.type()))) {
      line(param.name().span(), "java.util.Objects.requireNonNull(" + id(param.name()) + ");");
    }
  }

  private static boolean reference(Type t) {
    return !t.equals(Type.INT) && !t.equals(Type.FLOAT) && !t.equals(Type.BOOL);
  }

  private String parameters(List<Parameter> params) {
    return params.stream()
        .map(p -> java(symbols.type(p.type())) + " " + id(p.name()))
        .collect(Collectors.joining(", "));
  }

  private static String identifier(String name) {
    return SourceVersion.isKeyword(name, SourceVersion.RELEASE_21)
            || switch (name) {
              case "java",
                  "tlang",
                  "yield",
                  "sealed",
                  "permits",
                  "wait",
                  "notify",
                  "notifyAll",
                  "toString",
                  "hashCode",
                  "getClass",
                  "clone",
                  "finalize" ->
                  true;
              default -> false;
            }
        ? name + "$"
        : name;
  }

  private static String id(Token token) {
    return identifier(token.value());
  }

  private static String qualified(String module) {
    return Arrays.stream(module.split("\\."))
        .map(JavaEmitter::identifier)
        .collect(Collectors.joining("."));
  }

  private String qualify(String module, String name) {
    String id = identifier(name);
    if (module == null || module.isEmpty() || module.equals(currentModule)) {
      return id;
    }
    return qualified(module) + "." + id;
  }

  private String java(Type type) {
    return switch (type.name()) {
      case "Int" -> "long";
      case "Float" -> "double";
      case "Bool" -> "boolean";
      case "Str" -> "java.lang.String";
      case "List" -> "tlang.runtime.TList" + generics(type);
      case "Map" -> "tlang.runtime.TMap" + generics(type);
      case "Set" -> "tlang.runtime.TSet" + generics(type);
      case "Result", "Option", "Unit" -> "tlang.runtime." + type.name() + generics(type);
      default -> qualify(type.module(), type.name());
    };
  }

  private String generics(Type type) {
    if (type.arguments().isEmpty()) {
      return "";
    }
    return type.arguments().stream()
        .map(
            t ->
                switch (t.name()) {
                  case "Int" -> "java.lang.Long";
                  case "Float" -> "java.lang.Double";
                  case "Bool" -> "java.lang.Boolean";
                  default -> java(t);
                })
        .collect(Collectors.joining(", ", "<", ">"));
  }

  private String variant(Type type, String name) {
    if (type.name().equals("Option") || type.name().equals("Result")) {
      return type.arguments().isEmpty()
          ? name
          : "tlang.runtime." + type.name() + "." + name + generics(type);
    }
    return java(type) + "." + identifier(name);
  }

  private String local() {
    nextLocal++;
    return "$" + nextLocal;
  }

  private String store(Expression expr, String value) {
    String name = local();
    Span span = expr instanceof Pipe pipe ? pipe.step().span() : expr.span();
    line(span, java(checked.type(expr)) + " " + name + " = " + value + ";");
    return name;
  }

  // Java shares the supported escapes except for \$, which is specific to interpolation.
  private static String stringLiteral(String text) {
    var result = new StringBuilder();
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\\') {
        i++;
        c = text.charAt(i);
        if (c != '$') {
          result.append('\\');
        }
      }
      result.append(c);
    }
    return result.toString();
  }

  private String expression(Expression expr) {
    return switch (expr) {
      case Literal l ->
          switch (l.token().kind()) {
            case INT -> Long.parseLong(l.token().value().replace("_", "")) + "L";
            case STRING -> stringLiteral(l.token().value());
            default -> l.token().value();
          };
      case ListLiteral list -> {
        String items =
            list.elements().stream().map(this::expression).collect(Collectors.joining(", "));
        yield store(list, "new tlang.runtime.TList<>(java.util.List.of(" + items + "))");
      }
      case MapLiteral map -> map(map);
      case InterpolatedString string -> {
        var parts = new StringJoiner(" + ");
        for (var part : string.parts()) {
          parts.add(
              switch (part) {
                case InterpolatedString.Text text ->
                    "\"" + stringLiteral(text.token().value()) + "\"";
                case InterpolatedString.Embedded embedded ->
                    "tlang.runtime.TRuntime.show(" + expression(embedded.expression()) + ")";
              });
        }
        yield store(string, parts.toString());
      }
      case Name n ->
          switch (checked.target(n)) {
            case Checked.Target.Local(var name) -> identifier(name);
            case Checked.Target.Const(var module, var name) -> qualify(module, name);
            case Checked.Target.Variant(var owner, var name) -> construct(n, owner, name, "");
            default -> throw new IllegalStateException("Unexpected name target " + n);
          };
      case Member m ->
          switch (checked.target(m)) {
            case Checked.Target.Variant(var owner, var name) -> construct(m, owner, name, "");
            case Checked.Target.Const(var module, var name) -> qualify(module, name);
            case Checked.Target.Field(var name) ->
                store(m, expression(m.target()) + "." + identifier(name) + "()");
            default -> throw new IllegalStateException("Unexpected member target " + m);
          };
      case Paren p -> expression(p.expression());
      case Block b -> {
        if (checked.type(b).equals(Type.NEVER)) {
          line("{");
          indent++;
          block(b);
          indent--;
          line("}");
          yield "tlang.runtime.Unit.INSTANCE";
        }
        String result = local();
        line(b.span(), java(checked.type(b)) + " " + result + ";");
        line("{");
        indent++;
        Emitted body = block(b);
        if (!body.diverged()) {
          line(b.span(), result + " = " + body.value() + ";");
        }
        indent--;
        line("}");
        yield result;
      }
      case Binding b -> {
        String value = expression(b.value());
        if (!checked.type(b.value()).equals(Type.NEVER) && !b.name().value().equals("_")) {
          line(b.span(), java(checked.type(b.value())) + " " + id(b.name()) + " = " + value + ";");
        }
        yield "tlang.runtime.Unit.INSTANCE";
      }
      case Assign a -> {
        String value = expression(a.value());
        if (checked.type(a.value()).equals(Type.NEVER)) {
          yield "tlang.runtime.Unit.INSTANCE";
        }
        String name =
            switch (checked.target(a)) {
              case Checked.Target.Local(var local) -> identifier(local);
              default -> throw new IllegalStateException("Unexpected assign target " + a);
            };
        line(a.span(), name + " = " + value + ";");
        yield "tlang.runtime.Unit.INSTANCE";
      }
      case ForLoop loop -> {
        String iterable = expression(loop.iterable());
        String name = loop.variable().value().equals("_") ? local() : id(loop.variable());
        line(loop.span(), "for (var " + name + " : " + iterable + ".values()) {");
        indent++;
        block(loop.body());
        indent--;
        line("}");
        yield "tlang.runtime.Unit.INSTANCE";
      }
      case WhileLoop loop -> {
        line(loop.span(), "while (true) {");
        indent++;
        String condition = expression(loop.condition());
        line(loop.condition().span(), "if (!(" + condition + ")) {");
        indent++;
        line("break;");
        indent--;
        line("}");
        block(loop.body());
        indent--;
        line("}");
        yield "tlang.runtime.Unit.INSTANCE";
      }
      case Return ret -> {
        if (ret.value().isEmpty()) {
          line(ret.span(), "return tlang.runtime.Unit.INSTANCE;");
        } else if (checked.type(ret.value().get()).equals(Type.NEVER)) {
          expression(ret.value().get());
        } else {
          line(ret.span(), "return " + expression(ret.value().get()) + ";");
        }
        yield "tlang.runtime.Unit.INSTANCE";
      }
      case Conditional c -> {
        if (checked.type(c).equals(Type.NEVER)) {
          line(c.condition().span(), "if (" + expression(c.condition()) + ") {");
          assign(null, c.thenBranch());
          line("} else {");
          assign(null, c.elseBranch());
          line("}");
          yield "tlang.runtime.Unit.INSTANCE";
        }
        String result = local();
        line(c.span(), java(checked.type(c)) + " " + result + ";");
        line(c.condition().span(), "if (" + expression(c.condition()) + ") {");
        assign(result, c.thenBranch());
        line("} else {");
        assign(result, c.elseBranch());
        line("}");
        yield result;
      }
      case Match m -> match(m);
      case Propagate p -> propagate(p);
      case Call c -> invoke(c, c.arguments(), c.span());
      case Pipe p -> invoke(p, p.arguments(), p.step().span());
      case RecordLiteral r -> {
        Map<String, String> values = new HashMap<>();
        for (FieldInit field : r.fields()) {
          values.put(field.name().value(), expression(field.value()));
        }
        if (!(checked.target(r) instanceof Checked.Target.Record(var module, Struct s))) {
          throw new IllegalStateException("Unexpected record target " + r);
        }
        String args =
            s.fields().stream()
                .map(p -> values.get(p.name().value()))
                .collect(Collectors.joining(", "));
        yield constructRecord(r, module, s, args);
      }
      case Update u -> {
        String base = expression(u.target());
        Map<String, String> values = new HashMap<>();
        for (FieldInit field : u.fields()) {
          values.put(field.name().value(), expression(field.value()));
        }
        if (!(checked.target(u) instanceof Checked.Target.Record(var module, Struct s))) {
          throw new IllegalStateException("Unexpected update target " + u);
        }
        String args =
            s.fields().stream()
                .map(p -> values.getOrDefault(p.name().value(), base + "." + id(p.name()) + "()"))
                .collect(Collectors.joining(", "));
        yield constructRecord(u, module, s, args);
      }
      case Unary u -> {
        String operand = expression(u.expression());
        yield store(
            u,
            checked.type(u).equals(Type.INT)
                ? "java.lang.Math.negateExact(" + operand + ")"
                : (u.operation() == UnaryOp.NOT ? "!" : "-") + "(" + operand + ")");
      }
      case Binary b -> binary(b);
      default -> throw new IllegalStateException("Unchecked expression " + expr.getClass());
    };
  }

  private String map(MapLiteral map) {
    if (map.entries().isEmpty()) {
      return store(map, "new tlang.runtime.TMap<>(java.util.Map.of())");
    }
    String entries = local();
    line(
        map.span(),
        "var " + entries + " = new java.util.LinkedHashMap" + generics(checked.type(map)) + "();");
    for (MapLiteral.Entry entry : map.entries()) {
      String key = expression(entry.key());
      String value = expression(entry.value());
      line(map.span(), entries + ".put(" + key + ", " + value + ");");
    }
    return store(map, "new tlang.runtime.TMap<>(" + entries + ")");
  }

  private String invoke(Expression expr, List<Expression> arguments, Span span) {
    String args = arguments.stream().map(this::expression).collect(Collectors.joining(", "));
    return switch (checked.target(expr)) {
      case Checked.Target.Panic() -> {
        line(span, "throw new tlang.runtime.TPanicException(" + args + ");");
        yield "tlang.runtime.Unit.INSTANCE";
      }
      case Checked.Target.Std(var fn) -> store(expr, fn.javaTarget() + "(" + args + ")");
      case Checked.Target.Function(var module, var name) ->
          store(expr, qualify(module, name) + "(" + args + ")");
      case Checked.Target.Variant(var owner, var name) -> construct(expr, owner, name, args);
      default -> throw new IllegalStateException("Unexpected call target " + expr);
    };
  }

  private String construct(Expression expr, Type owner, String name, String args) {
    return store(expr, "new " + variant(owner, name) + "(" + args + ")");
  }

  private String constructRecord(Expression expr, String module, Struct s, String args) {
    return store(expr, "new " + qualify(module, s.name().value()) + "(" + args + ")");
  }

  private Emitted block(Block block) {
    String value = "tlang.runtime.Unit.INSTANCE";
    for (Expression item : block.items()) {
      value = expression(item);
      if (checked.type(item).equals(Type.NEVER)) {
        return new Emitted(value, true);
      }
    }
    return new Emitted(value, false);
  }

  private void assign(String result, Expression body) {
    indent++;
    emitBranch(result, body);
    indent--;
  }

  private boolean emitBranch(String result, Expression body) {
    boolean never = checked.type(body).equals(Type.NEVER);
    if (body instanceof Block b) {
      Emitted emitted = block(b);
      if (emitted.diverged() || never) {
        return true;
      }
      if (result != null) {
        line(b.span(), result + " = " + emitted.value() + ";");
      }
      return false;
    }
    String value = expression(body);
    if (never) {
      return true;
    }
    if (result != null) {
      line(body.span(), result + " = " + value + ";");
    }
    return false;
  }

  private void emitArmBody(String result, Expression body, String breakLabel) {
    indent++;
    boolean diverged = emitBranch(result, body);
    if (!diverged && breakLabel != null) {
      line("break " + breakLabel + ";");
    }
    indent--;
  }

  private String match(Match m) {
    Type type = checked.type(m);
    boolean never = type.equals(Type.NEVER);
    String result = null;
    if (!never) {
      result = local();
      line(m.span(), java(type) + " " + result + ";");
    }
    Type subject = checked.type(m.subject());
    if (m.arms().stream().anyMatch(arm -> arm.guard().isPresent())) {
      return guardedMatch(m, subject, result);
    }
    line(m.span(), "switch (" + expression(m.subject()) + ") {");
    indent++;
    for (Match.Arm arm : m.arms()) {
      String rawName = arm.variant().value();
      String name = simpleVariant(rawName);
      String args =
          arm.bindings().stream()
              .map(t -> "var " + (t.value().equals("_") ? local() : id(t)))
              .collect(Collectors.joining(", "));
      String label =
          rawName.equals("_") ? "default" : "case " + variant(subject, name) + "(" + args + ")";
      line(arm.variant().span(), label + " -> {");
      assign(result, arm.body());
      line("}");
    }
    indent--;
    line("}");
    return result == null ? "tlang.runtime.Unit.INSTANCE" : result;
  }

  private String guardedMatch(Match m, Type subject, String result) {
    String label = "match" + local();
    String target = expression(m.subject());
    line(m.span(), label + ": {");
    indent++;
    boolean fellThrough = true;
    for (Match.Arm arm : m.arms()) {
      String rawName = arm.variant().value();
      String name = simpleVariant(rawName);
      if (rawName.equals("_")) {
        if (arm.guard().isPresent()) {
          line(arm.variant().span(), "{");
          indent++;
          String cond = expression(arm.guard().get());
          line(arm.guard().get().span(), "if (" + cond + ") {");
          emitArmBody(result, arm.body(), label);
          line("}");
          indent--;
          line("}");
        } else {
          emitArmBody(result, arm.body(), null);
          fellThrough = false;
        }
      } else {
        String args =
            arm.bindings().stream()
                .map(t -> "var " + (t.value().equals("_") ? local() : id(t)))
                .collect(Collectors.joining(", "));
        line(
            arm.variant().span(),
            "if (" + target + " instanceof " + variant(subject, name) + "(" + args + ")) {");
        indent++;
        if (arm.guard().isPresent()) {
          String cond = expression(arm.guard().get());
          line(arm.guard().get().span(), "if (" + cond + ") {");
          emitArmBody(result, arm.body(), label);
          line("}");
        } else {
          emitArmBody(result, arm.body(), label);
        }
        indent--;
        line("}");
      }
    }
    if (fellThrough) {
      line(m.span(), "throw new java.lang.MatchException(null, null);");
    }
    indent--;
    line("}");
    return result == null ? "tlang.runtime.Unit.INSTANCE" : result;
  }

  private String propagate(Propagate p) {
    Type type = checked.type(p.operand());
    boolean option = type.name().equals("Option");
    String operand = expression(p.operand());
    String ok = local();
    line(
        p.span(),
        "if (!("
            + operand
            + " instanceof "
            + variant(type, option ? "Some" : "Ok")
            + " "
            + ok
            + ")) {");
    indent++;
    String failure =
        option
            ? "new tlang.runtime.Option.None<>()"
            : "new tlang.runtime.Result.Err<>((("
                + variant(type, "Err")
                + ") "
                + operand
                + ").error())";
    line(p.span(), "return " + failure + ";");
    indent--;
    line("}");
    return store(p, ok + ".value()");
  }

  private static String simpleVariant(String rawName) {
    if (rawName.equals("_")) {
      return rawName;
    }
    return rawName.substring(rawName.lastIndexOf('.') + 1);
  }

  private List<Declaration.Const> orderedConstants(List<Declaration.Const> constants) {
    var byName = new HashMap<String, Declaration.Const>();
    for (Declaration.Const c : constants) {
      byName.put(c.name().value(), c);
    }
    var result = new ArrayList<Declaration.Const>();
    var done = new java.util.HashSet<String>();
    var visiting = new java.util.HashSet<String>();
    for (Declaration.Const c : constants) {
      visitConstant(c, byName, result, done, visiting);
    }
    return result;
  }

  private void visitConstant(
      Declaration.Const current,
      Map<String, Declaration.Const> byName,
      List<Declaration.Const> result,
      java.util.Set<String> done,
      java.util.Set<String> visiting) {
    String name = current.name().value();
    if (done.contains(name) || !visiting.add(name)) {
      return;
    }
    var deps = new java.util.HashSet<String>();
    collectConstants(current.value(), deps);
    for (var entry : byName.entrySet()) {
      if (deps.contains(entry.getKey()) && !entry.getKey().equals(name)) {
        visitConstant(entry.getValue(), byName, result, done, visiting);
      }
    }
    visiting.remove(name);
    done.add(name);
    result.add(current);
  }

  private void collectConstants(Expression expr, java.util.Set<String> deps) {
    if (checked.targets().get(expr) instanceof Checked.Target.Const(var module, var name)
        && module.equals(currentModule)) {
      deps.add(name);
    }
    switch (expr) {
      case Literal ignored -> {}
      case Name ignored -> {}
      case ErrorExpression ignored -> {}
      case Unary u -> collectConstants(u.expression(), deps);
      case Binary b -> {
        collectConstants(b.left(), deps);
        collectConstants(b.right(), deps);
      }
      case Paren p -> collectConstants(p.expression(), deps);
      case Member m -> collectConstants(m.target(), deps);
      case Call c -> {
        collectConstants(c.callee(), deps);
        for (Expression arg : c.arguments()) {
          collectConstants(arg, deps);
        }
      }
      case Propagate p -> collectConstants(p.operand(), deps);
      case Pipe p -> {
        collectConstants(p.input(), deps);
        collectConstants(p.step(), deps);
      }
      case ListLiteral l -> {
        for (Expression element : l.elements()) {
          collectConstants(element, deps);
        }
      }
      case MapLiteral m -> {
        for (MapLiteral.Entry entry : m.entries()) {
          collectConstants(entry.key(), deps);
          collectConstants(entry.value(), deps);
        }
      }
      case RecordLiteral r -> {
        collectConstants(r.type(), deps);
        for (FieldInit field : r.fields()) {
          collectConstants(field.value(), deps);
        }
      }
      case Update u -> {
        collectConstants(u.target(), deps);
        for (FieldInit field : u.fields()) {
          collectConstants(field.value(), deps);
        }
      }
      case InterpolatedString s -> {
        for (InterpolatedString.Part part : s.parts()) {
          if (part instanceof InterpolatedString.Embedded embedded) {
            collectConstants(embedded.expression(), deps);
          }
        }
      }
      case Block b -> {
        for (Expression item : b.items()) {
          collectConstants(item, deps);
        }
      }
      case Binding b -> collectConstants(b.value(), deps);
      case Assign a -> collectConstants(a.value(), deps);
      case ForLoop f -> {
        collectConstants(f.iterable(), deps);
        collectConstants(f.body(), deps);
      }
      case WhileLoop w -> {
        collectConstants(w.condition(), deps);
        collectConstants(w.body(), deps);
      }
      case Return r -> r.value().ifPresent(v -> collectConstants(v, deps));
      case Match m -> {
        collectConstants(m.subject(), deps);
        for (Match.Arm arm : m.arms()) {
          arm.guard().ifPresent(g -> collectConstants(g, deps));
          collectConstants(arm.body(), deps);
        }
      }
      case Conditional c -> {
        collectConstants(c.condition(), deps);
        collectConstants(c.thenBranch(), deps);
        collectConstants(c.elseBranch(), deps);
      }
    }
  }

  private String binary(Binary b) {
    String left = expression(b.left());
    if (b.operation() == BinaryOp.AND || b.operation() == BinaryOp.OR) {
      String result = store(b, left);
      line(b.span(), "if (" + (b.operation() == BinaryOp.OR ? "!" : "") + result + ") {");
      assign(result, b.right());
      line("}");
      return result;
    }
    String right = expression(b.right());
    String args = "(" + left + ", " + right + ")";
    boolean exact = checked.type(b.left()).equals(Type.INT);
    return store(
        b,
        switch (b.operation()) {
          case ADD -> exact ? "java.lang.Math.addExact" + args : left + " + " + right;
          case SUBTRACT -> exact ? "java.lang.Math.subtractExact" + args : left + " - " + right;
          case MULTIPLY -> exact ? "java.lang.Math.multiplyExact" + args : left + " * " + right;
          case DIVIDE -> left + " / " + right;
          case REMAINDER -> left + " % " + right;
          case EQUAL -> "java.util.Objects.equals" + args;
          case NOT_EQUAL -> "!java.util.Objects.equals" + args;
          case LESS -> left + " < " + right;
          case LESS_EQUAL -> left + " <= " + right;
          case GREATER -> left + " > " + right;
          case GREATER_EQUAL -> left + " >= " + right;
          case AND, OR -> throw new IllegalStateException("Short-circuit operator");
        });
  }

  private void line(Span span, String text) {
    lines
        .append(lineNumber + 1)
        .append('\t')
        .append(indent * 2 + 1)
        .append('\t')
        .append(span.startLine())
        .append('\t')
        .append(span.startCol())
        .append('\t')
        .append(span.endLine())
        .append('\t')
        .append(span.endCol())
        .append('\n');
    line(text);
  }

  private void line(String text) {
    if (!text.isEmpty()) {
      code.append("  ".repeat(indent));
    }
    code.append(text).append('\n');
    lineNumber++;
  }
}
