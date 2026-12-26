package com.thelivan.tlang;

import com.thelivan.tlang.ast.Assertion;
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
import com.thelivan.tlang.ast.Lambda;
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
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import javax.lang.model.SourceVersion;

/** Lowers checked expressions in evaluation order so ? can return from the enclosing method. */
final class JavaEmitter {
  record Output(String className, String source, String lineMap, boolean runnable) {}

  private record Emitted(String value, boolean diverged) {
    Emitted(String value) {
      this(value, false);
    }
  }

  private static final Emitted DIVERGED = new Emitted("", true);
  private static final Emitted UNIT = new Emitted("tlang.runtime.Unit.INSTANCE");

  private final Checked checked;
  private final Symbols symbols;
  private String currentModule = "";
  private String simpleClassName = "";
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

  Output emit(SourceModule module, Tlang.Mode mode) {
    currentModule = module.name();
    String name = qualified(module.name());
    int dot = name.lastIndexOf('.');
    if (dot >= 0) {
      line("package " + name.substring(0, dot) + ";");
    }
    String simple = name.substring(dot + 1);
    simpleClassName = simple;
    if (mode == Tlang.Mode.TEST) {
      line("@tlang.runtime.TestModule(file = " + quote(symbols.problems.file()) + ")");
    }
    line("public final class " + simple + " {");
    indent++;
    line("private " + simple + "() {}");
    for (Declaration decl : module.declarations()) {
      if (!(decl instanceof Declaration.Const)) {
        line("");
      }
      String access = decl.exported() ? "public " : "private ";
      switch (decl) {
        case Struct s ->
            record(
                access,
                s.name(),
                typeParams(s.typeParams()),
                s.fields(),
                "",
                Symbols.typeParamNames(s.typeParams()));
        case Sum s -> {
          String sum = s.name().value();
          String tparams = typeParams(s.typeParams());
          Set<String> tparamNames = Symbols.typeParamNames(s.typeParams());
          line(s.name().span(), access + "sealed interface " + sum + tparams + " {");
          indent++;
          for (Variant v : s.variants()) {
            record(
                "public ",
                v.name(),
                tparams,
                v.fields(),
                " implements " + sum + tparams,
                tparamNames);
          }
          indent--;
          line("}");
        }
        case Function f -> function(access, f);
        case Declaration.Const ignored -> {} // Emit in dependency order below.
      }
    }
    // A Java static initializer must be able to complete normally, even for panic().
    for (Declaration.Const c : checked.constants()) {
      String access = c.exported() ? "public " : "private ";
      String type = java(symbols.type(c.type()));
      String init = "$init$" + id(c.name()) + "()";
      line("");
      line(c.span(), access + "static final " + type + " " + id(c.name()) + " = " + init + ";");
      line("private static " + type + " " + init + " {");
      indent++;
      emitReturn(c.span(), expression(c.value()));
      indent--;
      line("}");
    }
    if (mode == Tlang.Mode.TEST) {
      for (var test : module.tests()) {
        line("");
        line(
            "@tlang.runtime.TestModule.Case(name = "
                + quote(module.name() + "::" + test.name().stringValue())
                + ", line = "
                + test.span().startLine()
                + ", io = "
                + test.io()
                + ")");
        line(
            test.span(),
            "public static tlang.runtime.Unit $test$" + test.span().startLine() + "() {");
        indent++;
        emitReturn(test.body().span(), block(test.body()));
        indent--;
        line("}");
      }
    }
    boolean runnable =
        module.declarations().stream()
            .anyMatch(
                decl ->
                    decl instanceof Function main
                        && main.name().value().equals("main")
                        && main.typeParams().isEmpty()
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

  private void function(String access, Function f) {
    Set<String> tparamNames = Symbols.typeParamNames(f.typeParams());
    String tparams = f.typeParams().isEmpty() ? "" : typeParams(f.typeParams()) + " ";
    String type = java(symbols.type(f.result(), tparamNames));
    String name = id(f.name());
    String params = "(" + parameters(f.parameters(), true, tparamNames) + ") {";
    line(f.name().span(), access + "static " + tparams + type + " " + name + params);
    indent++;
    for (Parameter param : f.parameters()) {
      guard(param, true, tparamNames);
    }
    if (emitContracts("require", f.requires())) {
      if (!f.ensures().isEmpty()) {
        // Keep every return path, including ?, inside the body method.
        String body = "$body$" + name;
        String args =
            f.parameters().stream().map(p -> localName(p.name())).collect(Collectors.joining(", "));
        line(f.body().span(), type + " $result = " + body + "(" + args + ");");
        if (emitContracts("ensure", f.ensures())) {
          line(f.body().span(), "return $result;");
        }
        indent--;
        line("}");
        line("");
        line(f.name().span(), "private static " + tparams + type + " " + body + params);
        indent++;
      }
      emitReturn(f.body().span(), block(f.body()));
    }
    indent--;
    line("}");
  }

  private String sourceLocation(Span span, Expression expression) {
    return quote(symbols.problems.file())
        + ", "
        + span.startLine()
        + ", "
        + quote(symbols.problems.text(expression.span()));
  }

  private boolean emitContracts(String method, List<Expression> conditions) {
    for (Expression condition : conditions) {
      Emitted value = expression(condition);
      if (value.diverged()) {
        return false;
      }
      Span span = condition.span();
      line(
          span,
          "tlang.runtime.Contracts."
              + method
              + "("
              + value.value()
              + ", "
              + sourceLocation(span, condition)
              + ");");
    }
    return true;
  }

  private void record(
      String access,
      Token name,
      String tparams,
      List<Parameter> fields,
      String suffix,
      Set<String> tparamNames) {
    String signature =
        access
            + "record "
            + id(name)
            + tparams
            + "("
            + parameters(fields, false, tparamNames)
            + ")"
            + suffix;
    if (fields.stream().noneMatch(p -> reference(symbols.type(p.type(), tparamNames)))) {
      line(name.span(), signature + " {}");
      return;
    }
    line(name.span(), signature + " {");
    indent++;
    line(access + id(name) + " {");
    indent++;
    fields.forEach(field -> guard(field, false, tparamNames));
    indent--;
    line("}");
    indent--;
    line("}");
  }

  private void guard(Parameter param, boolean local, Set<String> tparamNames) {
    if (reference(symbols.type(param.type(), tparamNames))) {
      line(
          param.name().span(),
          "java.util.Objects.requireNonNull(" + parameterName(param, local) + ");");
    }
  }

  private static boolean reference(Type t) {
    return !t.equals(Type.INT) && !t.equals(Type.FLOAT) && !t.equals(Type.BOOL);
  }

  private static String typeParams(List<Token> typeParams) {
    if (typeParams.isEmpty()) {
      return "";
    }
    return typeParams.stream().map(Token::value).collect(Collectors.joining(", ", "<", ">"));
  }

  private String parameters(List<Parameter> params, boolean local, Set<String> tparamNames) {
    return params.stream()
        .map(p -> java(symbols.type(p.type(), tparamNames)) + " " + parameterName(p, local))
        .collect(Collectors.joining(", "));
  }

  private static String parameterName(Parameter param, boolean local) {
    return local ? localName(param.name()) : id(param.name());
  }

  // Keep bindings out of the namespace used for package-qualified Java calls.
  private static String localName(Token token) {
    return token.value().equals("_")
        ? "$unused$" + token.span().startLine() + "$" + token.span().startCol()
        : "$" + token.value();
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
    // Both branches can exit before producing an inferred collection, e.g. List[never].
    if (type.equals(Type.NEVER)) {
      return "java.lang.Void";
    }
    if (type.isVar()) {
      return type.name();
    }
    return switch (type.name()) {
      case "Int" -> "long";
      case "Float" -> "double";
      case "Bool" -> "boolean";
      case "Str" -> "java.lang.String";
      case "List" -> "tlang.runtime.TList" + generics(type);
      case "Map" -> "tlang.runtime.TMap" + generics(type);
      case "Set" -> "tlang.runtime.TSet" + generics(type);
      case "Fn" -> "tlang.runtime.Fn" + type.paramCount() + generics(type);
      case "IoFn" -> "tlang.runtime.IoFn" + type.paramCount() + generics(type);
      case "Result", "Option", "Unit" -> "tlang.runtime." + type.name() + generics(type);
      default -> qualify(type.module(), type.name()) + generics(type);
    };
  }

  private String generics(Type type) {
    return generics(type.arguments());
  }

  private String generics(List<Type> arguments) {
    if (arguments.isEmpty()) {
      return "";
    }
    return arguments.stream()
        .map(
            t -> {
              if (t.isVar()) {
                return t.name();
              }
              return switch (t.name()) {
                case "Int" -> "java.lang.Long";
                case "Float" -> "java.lang.Double";
                case "Bool" -> "java.lang.Boolean";
                default -> java(t);
              };
            })
        .collect(Collectors.joining(", ", "<", ">"));
  }

  private String variant(Type type, String name) {
    if (type.name().equals("Option") || type.name().equals("Result")) {
      return type.arguments().isEmpty()
          ? name
          : "tlang.runtime." + type.name() + "." + name + generics(type);
    }
    return qualify(type.module(), type.name()) + "." + identifier(name) + generics(type);
  }

  private String local() {
    nextLocal++;
    return "$" + nextLocal;
  }

  private Emitted store(Expression expr, String value) {
    String name = local();
    Span span = expr instanceof Pipe pipe ? pipe.step().span() : expr.span();
    line(span, java(checked.type(expr)) + " " + name + " = " + value + ";");
    return new Emitted(name);
  }

  private Emitted expression(Expression expr) {
    return switch (expr) {
      case Literal l ->
          new Emitted(
              switch (l.token().kind()) {
                case INT -> Long.parseLong(l.token().value().replace("_", "")) + "L";
                case STRING -> quote(l.token().stringValue());
                default -> l.token().value();
              });
      case ListLiteral list -> {
        Emitted items = arguments(list.elements());
        yield items.diverged()
            ? DIVERGED
            : store(list, "new tlang.runtime.TList<>(java.util.List.of(" + items.value() + "))");
      }
      case MapLiteral map -> map(map);
      case InterpolatedString string -> {
        var parts = new StringJoiner(" + ");
        for (var part : string.parts()) {
          switch (part) {
            case InterpolatedString.Text text -> parts.add(quote(text.token().stringValue()));
            case InterpolatedString.Embedded embedded -> {
              Emitted value = expression(embedded.expression());
              if (value.diverged()) {
                yield DIVERGED;
              }
              parts.add("tlang.runtime.TRuntime.show(" + value.value() + ")");
            }
          }
        }
        yield store(string, parts.toString());
      }
      case Name n ->
          switch (checked.target(n)) {
            case Checked.Target.Local local -> {
              String name = localName(n.identifier());
              yield local.mutable() ? store(n, name) : new Emitted(name);
            }
            // Reading an imported field may initialize its class and panic.
            case Checked.Target.Const(var module, var name) ->
                module.equals(currentModule)
                    ? new Emitted(identifier(name))
                    : store(n, qualify(module, name));
            case Checked.Target.Variant(var owner, var name) -> construct(n, owner, name, "");
            case Checked.Target.FunctionRef(var module, var name) ->
                store(n, methodRef(module, name));
            case Checked.Target.StdRef(var fn) -> store(n, stdMethodRef(fn));
            default -> throw new IllegalStateException("Unexpected name target " + n);
          };
      case Member m ->
          switch (checked.target(m)) {
            case Checked.Target.Variant(var owner, var name) -> construct(m, owner, name, "");
            case Checked.Target.Const(var module, var name) -> store(m, qualify(module, name));
            case Checked.Target.FunctionRef(var module, var name) ->
                store(m, methodRef(module, name));
            case Checked.Target.StdRef(var fn) -> store(m, stdMethodRef(fn));
            case Checked.Target.Field(var name) -> {
              Emitted target = expression(m.target());
              yield target.diverged()
                  ? DIVERGED
                  : store(m, target.value() + "." + identifier(name) + "()");
            }
            default -> throw new IllegalStateException("Unexpected member target " + m);
          };
      case Paren p -> expression(p.expression());
      case Block b -> {
        String result = declareResult(b);
        line("{");
        boolean diverged = assign(result, b);
        line("}");
        yield diverged ? DIVERGED : new Emitted(result);
      }
      case Binding b -> {
        Emitted value = expression(b.value());
        if (value.diverged()) {
          yield DIVERGED;
        }
        if (!b.name().value().equals("_")) {
          line(
              b.span(),
              java(checked.type(b.value()))
                  + " "
                  + localName(b.name())
                  + " = "
                  + value.value()
                  + ";");
        }
        yield UNIT;
      }
      case Assign a -> {
        Emitted value = expression(a.value());
        if (value.diverged()) {
          yield DIVERGED;
        }
        line(a.span(), localName(a.name()) + " = " + value.value() + ";");
        yield UNIT;
      }
      case ForLoop loop -> {
        Emitted iterable = expression(loop.iterable());
        if (iterable.diverged()) {
          yield DIVERGED;
        }
        line(
            loop.span(),
            "for (var " + localName(loop.variable()) + " : " + iterable.value() + ".values()) {");
        indent++;
        block(loop.body());
        indent--;
        line("}");
        yield UNIT;
      }
      case WhileLoop loop -> {
        line(loop.span(), "while (true) {");
        indent++;
        Emitted condition = expression(loop.condition());
        if (!condition.diverged()) {
          line(loop.condition().span(), "if (!(" + condition.value() + ")) {");
          indent++;
          line("break;");
          indent--;
          line("}");
          block(loop.body());
        }
        indent--;
        line("}");
        yield condition.diverged() ? DIVERGED : UNIT;
      }
      case Assertion assertion -> assertion(assertion);
      case Return ret -> {
        emitReturn(ret.span(), ret.value().map(this::expression).orElse(UNIT));
        yield DIVERGED;
      }
      case Conditional c -> {
        Emitted condition = expression(c.condition());
        if (condition.diverged()) {
          yield DIVERGED;
        }
        String result = declareResult(c);
        line(c.condition().span(), "if (" + condition.value() + ") {");
        boolean thenExits = assign(result, c.thenBranch());
        line("} else {");
        boolean elseExits = assign(result, c.elseBranch());
        line("}");
        yield thenExits && elseExits ? DIVERGED : new Emitted(result);
      }
      case Match m -> match(m);
      case Lambda l -> lambda(l);
      case Propagate p -> propagate(p);
      case Call c -> invoke(c, c.callee(), c.arguments(), c.span());
      case Pipe p -> invoke(p, p.step().callee(), p.arguments(), p.step().span());
      case RecordLiteral r -> recordValue(r, r.fields(), "");
      case Update u -> {
        Emitted base = expression(u.target());
        yield base.diverged() ? DIVERGED : recordValue(u, u.fields(), base.value());
      }
      case Unary u -> {
        Emitted operand = expression(u.expression());
        if (operand.diverged()) {
          yield DIVERGED;
        }
        yield store(
            u,
            checked.type(u).equals(Type.INT)
                ? "java.lang.Math.negateExact(" + operand.value() + ")"
                : (u.operation() == UnaryOp.NOT ? "!" : "-") + "(" + operand.value() + ")");
      }
      case Binary b -> binary(b);
      default -> throw new IllegalStateException("Unchecked expression " + expr.getClass());
    };
  }

  private Emitted recordValue(Expression expr, List<FieldInit> fields, String base) {
    Map<String, String> values = new HashMap<>();
    for (FieldInit field : fields) {
      Emitted value = expression(field.value());
      if (value.diverged()) {
        return DIVERGED;
      }
      values.put(field.name().value(), value.value());
    }
    if (!(checked.target(expr) instanceof Checked.Target.Record(var module, Struct s))) {
      throw new IllegalStateException("Unexpected record target " + expr);
    }
    String args =
        s.fields().stream()
            .map(p -> values.getOrDefault(p.name().value(), base + "." + id(p.name()) + "()"))
            .collect(Collectors.joining(", "));
    return store(
        expr,
        "new "
            + qualify(module, s.name().value())
            + generics(checked.type(expr))
            + "("
            + args
            + ")");
  }

  private Emitted map(MapLiteral map) {
    if (map.entries().isEmpty()) {
      return store(map, "new tlang.runtime.TMap<>(java.util.Map.of())");
    }
    String entries = local();
    line(
        map.span(),
        "var " + entries + " = new java.util.LinkedHashMap" + generics(checked.type(map)) + "();");
    for (MapLiteral.Entry entry : map.entries()) {
      Emitted key = expression(entry.key());
      if (key.diverged()) {
        return DIVERGED;
      }
      Emitted value = expression(entry.value());
      if (value.diverged()) {
        return DIVERGED;
      }
      line(map.span(), entries + ".put(" + key.value() + ", " + value.value() + ");");
    }
    return store(map, "new tlang.runtime.TMap<>(" + entries + ")");
  }

  private Emitted arguments(List<Expression> arguments) {
    var values = new StringJoiner(", ");
    for (Expression arg : arguments) {
      Emitted value = expression(arg);
      if (value.diverged()) {
        return DIVERGED;
      }
      values.add(value.value());
    }
    return new Emitted(values.toString());
  }

  private String ownerClass(String module) {
    if (module == null || module.isEmpty() || module.equals(currentModule)) {
      return simpleClassName;
    }
    return qualified(module);
  }

  private String methodRef(String module, String name) {
    return ownerClass(module) + "::" + identifier(name);
  }

  private static String stdMethodRef(Stdlib.Function fn) {
    int dot = fn.javaTarget().lastIndexOf('.');
    return fn.javaTarget().substring(0, dot) + "::" + fn.javaTarget().substring(dot + 1);
  }

  private Emitted lambda(Lambda l) {
    String name = local();
    String params =
        l.parameters().stream()
            .map(p -> localName(p.name()))
            .collect(Collectors.joining(", ", "(", ")"));
    line(l.span(), java(checked.type(l)) + " " + name + " = " + params + " -> {");
    indent++;
    emitReturn(l.body().span(), block(l.body()));
    indent--;
    line("};");
    return new Emitted(name);
  }

  private Emitted invoke(
      Expression expr, Expression callee, List<Expression> arguments, Span span) {
    Checked.Target target = checked.target(expr);
    if (target instanceof Checked.Target.Invoke) {
      Emitted fn;
      Emitted values;
      if (expr instanceof Pipe) {
        values = arguments(arguments);
        if (values.diverged()) {
          return DIVERGED;
        }
        fn = expression(callee);
        if (fn.diverged()) {
          return DIVERGED;
        }
      } else {
        fn = expression(callee);
        if (fn.diverged()) {
          return DIVERGED;
        }
        values = arguments(arguments);
        if (values.diverged()) {
          return DIVERGED;
        }
      }
      return store(expr, fn.value() + ".apply(" + values.value() + ")");
    }
    Emitted values = arguments(arguments);
    if (values.diverged()) {
      return DIVERGED;
    }
    String args = values.value();
    return switch (target) {
      case Checked.Target.Panic() -> {
        line(span, "throw new tlang.runtime.TPanicException(" + args + ");");
        yield DIVERGED;
      }
      case Checked.Target.Std(var fn) -> store(expr, fn.javaTarget() + "(" + args + ")");
      case Checked.Target.Function(var module, var name, var typeArgs) -> {
        String call =
            typeArgs.isEmpty()
                ? qualify(module, name) + "(" + args + ")"
                : ownerClass(module)
                    + "."
                    + generics(typeArgs)
                    + identifier(name)
                    + "("
                    + args
                    + ")";
        yield store(expr, call);
      }
      case Checked.Target.Variant(var owner, var name) -> construct(expr, owner, name, args);
      default -> throw new IllegalStateException("Unexpected call target " + expr);
    };
  }

  private Emitted construct(Expression expr, Type owner, String name, String args) {
    return store(expr, "new " + variant(owner, name) + "(" + args + ")");
  }

  private Emitted block(Block block) {
    Emitted value = UNIT;
    for (Expression item : block.items()) {
      value = expression(item);
      if (value.diverged()) {
        break;
      }
    }
    return value;
  }

  private void emitReturn(Span span, Emitted value) {
    if (!value.diverged()) {
      line(span, "return " + value.value() + ";");
    }
  }

  private String declareResult(Expression expr) {
    Type type = checked.type(expr);
    if (type.equals(Type.NEVER)) {
      return "";
    }
    String result = local();
    line(expr.span(), java(type) + " " + result + ";");
    return result;
  }

  private boolean assign(String result, Expression body) {
    indent++;
    boolean diverged = emitBranch(result, body);
    indent--;
    return diverged;
  }

  private boolean emitBranch(String result, Expression body) {
    Emitted value = body instanceof Block b ? block(b) : expression(body);
    if (!value.diverged()) {
      line(body.span(), result + " = " + value.value() + ";");
    }
    return value.diverged();
  }

  private String pattern(Type subject, Match.Arm arm) {
    String name = arm.variant().value();
    String args =
        arm.bindings().stream().map(t -> "var " + localName(t)).collect(Collectors.joining(", "));
    return variant(subject, name.substring(name.lastIndexOf('.') + 1)) + "(" + args + ")";
  }

  private Emitted match(Match m) {
    Emitted target = expression(m.subject());
    if (target.diverged()) {
      return DIVERGED;
    }
    String result = declareResult(m);
    Type subject = checked.type(m.subject());
    if (m.arms().stream().anyMatch(arm -> arm.guard().isPresent())) {
      return guardedMatch(m, subject, target.value(), result);
    }
    line(m.span(), "switch (" + target.value() + ") {");
    indent++;
    boolean diverged = true;
    for (Match.Arm arm : m.arms()) {
      String label =
          arm.variant().value().equals("_") ? "default" : "case " + pattern(subject, arm);
      line(arm.variant().span(), label + " -> {");
      diverged &= assign(result, arm.body());
      line("}");
    }
    indent--;
    line("}");
    return diverged ? DIVERGED : new Emitted(result);
  }

  private Emitted guardedMatch(Match m, Type subject, String target, String result) {
    String label = "match" + local();
    line(m.span(), label + ": {");
    indent++;
    boolean fellThrough = true;
    boolean diverged = true;
    for (Match.Arm arm : m.arms()) {
      boolean wildcard = arm.variant().value().equals("_");
      String test = wildcard ? "" : "if (" + target + " instanceof " + pattern(subject, arm) + ") ";
      line(arm.variant().span(), test + "{");
      indent++;
      Emitted guard = arm.guard().map(this::expression).orElse(UNIT);
      if (!guard.diverged()) {
        if (arm.guard().isPresent()) {
          line(arm.guard().get().span(), "if (" + guard.value() + ") {");
          indent++;
        }
        if (!emitBranch(result, arm.body())) {
          diverged = false;
          line("break " + label + ";");
        }
        if (arm.guard().isPresent()) {
          indent--;
          line("}");
        }
      }
      indent--;
      line("}");
      if (wildcard && (arm.guard().isEmpty() || guard.diverged())) {
        fellThrough = false;
        break;
      }
    }
    if (fellThrough) {
      line(m.span(), "throw new java.lang.MatchException(null, null);");
    }
    indent--;
    line("}");
    return diverged ? DIVERGED : new Emitted(result);
  }

  private Emitted propagate(Propagate p) {
    Type type = checked.type(p.operand());
    boolean option = type.name().equals("Option");
    Emitted value = expression(p.operand());
    if (value.diverged()) {
      return DIVERGED;
    }
    String operand = value.value();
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

  private Emitted binary(Binary b) {
    Emitted lhs = expression(b.left());
    if (lhs.diverged()) {
      return DIVERGED;
    }
    String left = lhs.value();
    if (b.operation() == BinaryOp.AND || b.operation() == BinaryOp.OR) {
      Emitted result = store(b, left);
      line(b.span(), "if (" + (b.operation() == BinaryOp.OR ? "!" : "") + result.value() + ") {");
      assign(result.value(), b.right());
      line("}");
      return result;
    }
    Emitted rhs = expression(b.right());
    if (rhs.diverged()) {
      return DIVERGED;
    }
    return operation(b, left, rhs.value());
  }

  private Emitted operation(Binary b, String left, String right) {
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

  private static String quote(String text) {
    return "\""
        + text.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
        + "\"";
  }

  private static String comparison(BinaryOp op) {
    return switch (op) {
      case EQUAL -> "==";
      case NOT_EQUAL -> "!=";
      case LESS -> "<";
      case LESS_EQUAL -> "<=";
      case GREATER -> ">";
      case GREATER_EQUAL -> ">=";
      default -> "";
    };
  }

  private Emitted assertion(Assertion assertion) {
    Expression expr = assertion.condition();
    while (expr instanceof Paren paren) {
      expr = paren.expression();
    }
    Emitted condition;
    String call;
    if (expr instanceof Binary b && !comparison(b.operation()).isEmpty()) {
      Emitted left = expression(b.left());
      if (left.diverged()) {
        return DIVERGED;
      }
      Emitted right = expression(b.right());
      if (right.diverged()) {
        return DIVERGED;
      }
      condition = operation(b, left.value(), right.value());
      call =
          "assertComparison(false, "
              + left.value()
              + ", "
              + right.value()
              + ", "
              + quote(comparison(b.operation()))
              + ", ";
    } else {
      condition = expression(expr);
      if (condition.diverged()) {
        return DIVERGED;
      }
      call = "assertTrue(false, ";
    }
    line(assertion.span(), "if (!(" + condition.value() + ")) {");
    indent++;
    Emitted message = assertion.message().map(this::expression).orElse(new Emitted("\"\""));
    if (!message.diverged()) {
      line(
          assertion.span(),
          "tlang.runtime.PowerAssert."
              + call
              + sourceLocation(assertion.span(), assertion.condition())
              + ", "
              + message.value()
              + ");");
    }
    indent--;
    line("}");
    return UNIT;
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
