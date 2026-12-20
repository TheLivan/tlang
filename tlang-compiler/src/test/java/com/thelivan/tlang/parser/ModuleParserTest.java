package com.thelivan.tlang.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.ast.Assertion;
import com.thelivan.tlang.ast.Assign;
import com.thelivan.tlang.ast.Binary;
import com.thelivan.tlang.ast.Binding;
import com.thelivan.tlang.ast.Block;
import com.thelivan.tlang.ast.Call;
import com.thelivan.tlang.ast.Conditional;
import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.ForLoop;
import com.thelivan.tlang.ast.ImportDecl;
import com.thelivan.tlang.ast.InterpolatedString;
import com.thelivan.tlang.ast.Literal;
import com.thelivan.tlang.ast.Match;
import com.thelivan.tlang.ast.Name;
import com.thelivan.tlang.ast.RecordLiteral;
import com.thelivan.tlang.ast.Return;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.ast.TestDecl;
import com.thelivan.tlang.ast.WhileLoop;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;
import com.thelivan.tlang.lexer.TokenKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModuleParserTest {
  private static SourceModule parse(String source) {
    var bag = new DiagnosticBag();
    SourceModule module = Parser.parseModule("shapes.tl", source, bag);
    assertTrue(bag.diagnostics().isEmpty(), () -> bag.diagnostics().toString());
    return module;
  }

  private static <T> T only(Class<T> type, List<?> items) {
    assertEquals(1, items.size());
    return assertInstanceOf(type, items.getFirst());
  }

  @Test
  void parsesModuleHeaderImportsAndEmptyBody() {
    var module = parse("module app.main\nimport std.io\nimport std.math\n");
    assertEquals("app.main", module.name());
    assertEquals(
        List.of("std.io", "std.math"),
        module.imports().stream().map(i -> i.module().value()).toList());
    assertEquals(new Span(2, 8, 2, 14), module.imports().getFirst().span());
    assertEquals(new Span(1, 8, 1, 16), module.nameSpan());
    assertTrue(module.declarations().isEmpty());
    assertTrue(module.tests().isEmpty());
  }

  @Test
  void parsesFunctionContractsWithMultilineConditions() {
    var module =
        parse(
            """
        module demo
        pub io fn f(x: Int) -> Option[Int] requires x >= 0
          requires x <
            10
          ensures match result {
            Some(v) -> v == x
            None -> false
          }
        { Some(x) }
        """);
    var f = only(Declaration.Function.class, module.declarations());
    assertEquals(2, f.requires().size());
    assertEquals(new Span(3, 12, 4, 7), f.requires().getLast().span());
    assertEquals(new Span(5, 11, 8, 4), only(Match.class, f.ensures()).span());
  }

  @Test
  void recoversAtNextDeclarationAfterMalformedContract() {
    for (String header :
        List.of("requires", "ensures true {}", "requires true", "ensures true requires false")) {
      var bag = new DiagnosticBag();
      var module =
          Parser.parseModule("demo.tl", "module demo\nfn f()\n  " + header + "\nfn next() {}", bag);
      assertEquals(ErrorCode.E004_SYNTAX_ERROR, bag.diagnostics().getFirst().code());
      assertEquals("next", only(Declaration.Function.class, module.declarations()).name().value());
    }
  }

  @Test
  void parsesRecordsWithCommasOrNewlinesAndTypeArguments() {
    var module =
        parse(
            """
        module m

        pub record Item { name: Str, price: Int }

        record Cart {
          items: List[Item]
          index: Map[Str, List[Int]],
        }
        """);
    var item = assertInstanceOf(Declaration.Struct.class, module.declarations().get(0));
    assertTrue(item.exported());
    assertEquals("Item", item.name().value());
    assertEquals(
        List.of("name", "price"), item.fields().stream().map(f -> f.name().value()).toList());
    var cart = assertInstanceOf(Declaration.Struct.class, module.declarations().get(1));
    assertFalse(cart.exported());
    var items = cart.fields().get(0).type();
    assertEquals("List", items.name().value());
    assertEquals("Item", items.arguments().getFirst().name().value());
    var index = cart.fields().get(1).type();
    assertEquals(2, index.arguments().size());
    assertEquals("List", index.arguments().get(1).name().value());
    assertEquals("Int", index.arguments().get(1).arguments().getFirst().name().value());
  }

  @Test
  void parsesEnumWithUnitAndPositionalVariants() {
    var module =
        parse(
            """
        module m
        pub enum Shape {
          Unit
          Circle(radius: Float)
          Rect(w: Float, h: Float,)
        }
        """);
    var shape = only(Declaration.Sum.class, module.declarations());
    assertTrue(shape.exported());
    assertEquals(3, shape.variants().size());
    assertTrue(shape.variants().get(0).fields().isEmpty());
    assertEquals("radius", shape.variants().get(1).fields().getFirst().name().value());
    assertEquals(2, shape.variants().get(2).fields().size());
  }

  @Test
  void parsesFunctionsWithDefaultUnitResult() {
    var module =
        parse(
            """
        module m
        pub fn area(w: Float, h: Float) -> Float {
          w * h
        }
        io fn main() {
          io.println("hi")
        }
        """);
    var area = assertInstanceOf(Declaration.Function.class, module.declarations().get(0));
    assertTrue(area.exported());
    assertFalse(area.io());
    assertEquals(TokenKind.FN, area.keyword().kind());
    assertEquals("Float", area.result().name().value());
    assertEquals(2, area.parameters().size());
    assertEquals(1, area.body().items().size());
    var main = assertInstanceOf(Declaration.Function.class, module.declarations().get(1));
    assertTrue(main.io());
    assertFalse(main.exported());
    assertEquals("main", main.name().value());
    assertEquals("Unit", main.result().name().value());
    assertEquals(new Span(5, 13, 5, 13), main.result().name().span());
    assertInstanceOf(Call.class, main.body().items().getFirst());
  }

  @Test
  void parsesBlocksWithBindingsAndAnnotations() {
    var module =
        parse(
            """
        module m
        fn f(x: Int) -> Int {
          let a = x + 1
          let b: Int = a * 2
          b
        }
        """);
    var body = only(Declaration.Function.class, module.declarations()).body();
    assertEquals(3, body.items().size());
    var a = assertInstanceOf(Binding.class, body.items().get(0));
    assertEquals("a", a.name().value());
    assertTrue(a.annotation().isEmpty());
    var b = assertInstanceOf(Binding.class, body.items().get(1));
    assertEquals("Int", b.annotation().orElseThrow().name().value());
    assertEquals(new Span(4, 3, 4, 21), b.span());
    assertInstanceOf(Name.class, body.items().get(2));
    assertEquals(new Span(2, 21, 6, 2), body.span());
  }

  @Test
  void parsesMutableBindingsAssignmentsAndLoops() {
    var module =
        parse(
            """
        module m
        fn f(xs: List[Int]) {
          var acc = 0
          let limit = 2
          for x in xs {
            acc = acc + x
          }
          while acc > limit {
            acc = acc - 1
          }
          return
        }
        """);
    var body = only(Declaration.Function.class, module.declarations()).body();
    assertEquals(5, body.items().size());
    var acc = assertInstanceOf(Binding.class, body.items().get(0));
    assertTrue(acc.mutable());
    var limit = assertInstanceOf(Binding.class, body.items().get(1));
    assertFalse(limit.mutable());
    var loop = assertInstanceOf(ForLoop.class, body.items().get(2));
    assertEquals("x", loop.variable().value());
    assertEquals(new Span(5, 3, 7, 4), loop.span());
    var assign = assertInstanceOf(Assign.class, loop.body().items().getFirst());
    assertEquals("acc", assign.name().value());
    var whileLoop = assertInstanceOf(WhileLoop.class, body.items().get(3));
    assertEquals(new Span(8, 3, 10, 4), whileLoop.span());
    var ret = assertInstanceOf(Return.class, body.items().get(4));
    assertTrue(ret.value().isEmpty());
  }

  @Test
  void returnExpressionMustStartOnTheSameLine() {
    var module =
        parse(
            """
        module m
        fn value() -> Int {
          return 1 + 2
        }
        fn bare() {
          return
          1
        }
        fn atBrace() {
          return }
        """);
    var value = assertInstanceOf(Declaration.Function.class, module.declarations().get(0)).body();
    assertEquals(1, value.items().size());
    var ret = assertInstanceOf(Return.class, value.items().getFirst());
    assertInstanceOf(Binary.class, ret.value().orElseThrow());
    var bare = assertInstanceOf(Declaration.Function.class, module.declarations().get(1)).body();
    assertEquals(2, bare.items().size());
    assertTrue(assertInstanceOf(Return.class, bare.items().getFirst()).value().isEmpty());
    assertInstanceOf(Literal.class, bare.items().get(1));
    var atBrace = assertInstanceOf(Declaration.Function.class, module.declarations().get(2)).body();
    assertEquals(1, atBrace.items().size());
    assertTrue(assertInstanceOf(Return.class, atBrace.items().getFirst()).value().isEmpty());
  }

  @Test
  void parsesMatchArms() {
    var module =
        parse(
            """
        module m
        fn area(s: Shape) -> Float {
          match s {
            Unit -> 0.0
            Shape.Circle(r) -> r * r
            Rect(w, _) -> {
              w
            }
            _ -> 1.0
          }
        }
        """);
    var body = only(Declaration.Function.class, module.declarations()).body();
    var match = assertInstanceOf(Match.class, only(Match.class, body.items()));
    assertEquals(4, match.arms().size());
    var plain = match.arms().get(0);
    assertEquals("Unit", plain.variant().value());
    assertTrue(plain.bindings().isEmpty());
    var qualified = match.arms().get(1);
    assertEquals("Shape.Circle", qualified.variant().value());
    assertEquals(new Span(5, 5, 5, 17), qualified.variant().span());
    assertEquals(List.of("r"), qualified.bindings().stream().map(t -> t.value()).toList());
    var rect = match.arms().get(2);
    assertEquals(List.of("w", "_"), rect.bindings().stream().map(t -> t.value()).toList());
    assertTrue(rect.guard().isEmpty());
    assertInstanceOf(Block.class, rect.body());
    assertEquals("_", match.arms().get(3).variant().value());
  }

  @Test
  void parsesMatchArmGuards() {
    var module =
        parse(
            """
        module m
        fn f(r: Result[Int, Str]) -> Int {
          match r {
            Ok(n) if n > 0 && n < 10 -> n
            Ok(_) -> 0
            _ if true -> -1
            _ -> -2
          }
        }
        """);
    var body = only(Declaration.Function.class, module.declarations()).body();
    var match = assertInstanceOf(Match.class, only(Match.class, body.items()));
    assertEquals(4, match.arms().size());
    assertTrue(match.arms().get(0).guard().isPresent());
    assertTrue(match.arms().get(1).guard().isEmpty());
    assertTrue(match.arms().get(2).guard().isPresent());
    assertTrue(match.arms().get(3).guard().isEmpty());
  }

  @Test
  void parsesIfElseChainsAndMissingElse() {
    var module =
        parse(
            """
        module m
        fn sign(n: Int) -> Int {
          if n < 0 { -1 } else if n == 0 { 0 } else { 1 }
        }
        fn log(n: Int) {
          if n > 0 {
            n
          }
        }
        """);
    var chain =
        assertInstanceOf(
            Conditional.class,
            only(
                Conditional.class,
                ((Declaration.Function) module.declarations().get(0)).body().items()));
    var nested =
        assertInstanceOf(Conditional.class, only(Conditional.class, chain.elseBranch().items()));
    assertEquals(1, nested.elseBranch().items().size());
    var open =
        assertInstanceOf(
            Conditional.class,
            only(
                Conditional.class,
                ((Declaration.Function) module.declarations().get(1)).body().items()));
    assertTrue(open.elseBranch().items().isEmpty());
  }

  @Test
  void typeNamesBeforeABraceDoNotStartRecordLiteralsInConditionsOrSubjects() {
    var module =
        parse(
            """
        module m
        fn f(c: Color) -> Int {
          if c == Color.Red { 1 } else { 2 }
          match Color.Red {
            _ -> Point { x: 1, y: 2 }
          }
        }
        """);
    var body = ((Declaration.Function) module.declarations().getFirst()).body();
    assertInstanceOf(Conditional.class, body.items().get(0));
    var match = assertInstanceOf(Match.class, body.items().get(1));
    assertInstanceOf(RecordLiteral.class, match.arms().getFirst().body());
  }

  @Test
  void parsesQualifiedAndDirectImports() {
    var module =
        parse(
            """
            module app.main
            import app.tax
            import app.tax.{calcVat, Rate,}
            import std.str.{trim}
            """);
    assertEquals(3, module.imports().size());
    var qualified = module.imports().get(0);
    assertTrue(qualified.qualified());
    assertEquals("app.tax", qualified.module().value());
    assertEquals("tax", qualified.alias());
    assertEquals(new Span(2, 8, 2, 15), qualified.span());
    var direct = module.imports().get(1);
    assertFalse(direct.qualified());
    assertEquals("app.tax", direct.module().value());
    assertEquals(List.of("calcVat", "Rate"), direct.names().stream().map(t -> t.value()).toList());
    assertEquals(new Span(3, 8, 3, 32), direct.span());
    assertEquals("std.str", module.imports().get(2).module().value());
  }

  @Test
  void parsesConstantsAndQualifiedTypes() {
    var module =
        parse(
            """
            module app.main
            pub let MAX_ITEMS: Int = 100
            let rate: tax.Rate = x
            let total: List[tax.Rate] = []
            """);
    var max = assertInstanceOf(Declaration.Const.class, module.declarations().get(0));
    assertTrue(max.exported());
    assertEquals("MAX_ITEMS", max.name().value());
    assertEquals("Int", max.type().name().value());
    assertEquals(new Span(2, 1, 2, 29), max.span());
    var rate = assertInstanceOf(Declaration.Const.class, module.declarations().get(1));
    assertEquals("tax", rate.type().qualifier().orElseThrow().value());
    assertEquals("Rate", rate.type().name().value());
    var list = assertInstanceOf(Declaration.Const.class, module.declarations().get(2));
    assertEquals("List", list.type().name().value());
    assertEquals("tax", list.type().arguments().getFirst().qualifier().orElseThrow().value());
  }

  @Test
  void recordsFullDeclarationSpans() {
    var module =
        parse(
            """
            module m
            pub record Item { name: Str }
            enum Color { Red }
            pub fn area(w: Float) -> Float {
              w
            }
            """);
    assertEquals(new Span(2, 1, 2, 30), module.declarations().get(0).span());
    assertEquals(new Span(3, 1, 3, 19), module.declarations().get(1).span());
    assertEquals(new Span(4, 1, 6, 2), module.declarations().get(2).span());
  }

  @Test
  void copiesCollectionsDefensively() {
    var imports = new java.util.ArrayList<ImportDecl>();
    var tests = new java.util.ArrayList<TestDecl>();
    var module = new SourceModule("m", new Span(1, 1, 1, 1), imports, List.of(), tests);
    imports.add(
        new ImportDecl(
            new Token(TokenKind.IDENT, "std.io", new Span(1, 1, 1, 7)),
            List.of(),
            new Span(1, 1, 1, 7)));
    tests.add(
        new TestDecl(
            false,
            new Token(TokenKind.STRING, "\"t\"", new Span(1, 6, 1, 9)),
            new Block(List.of(), new Span(1, 10, 1, 12)),
            new Span(1, 1, 1, 12)));
    assertTrue(module.imports().isEmpty());
    assertTrue(module.tests().isEmpty());
  }

  @Test
  void parsesPureAndIoTestsInterleavedWithDeclarations() {
    var module =
        parse(
            """
            module m
            test "adds" {
              assert 1 + 2 == 3
              assert true, "ok"
            }
            fn helper() -> Int { 1 }
            io test "prints" {
              assert true,
                "got ${1}"
            }
            """);
    assertEquals(1, module.declarations().size());
    assertEquals("helper", module.declarations().getFirst().name().value());
    assertEquals(2, module.tests().size());

    var pure = module.tests().get(0);
    assertFalse(pure.io());
    assertEquals(TokenKind.STRING, pure.name().kind());
    assertEquals("\"adds\"", pure.name().value());
    assertEquals(new Span(2, 6, 2, 12), pure.name().span());
    assertEquals(new Span(2, 1, 5, 2), pure.span());
    assertEquals(2, pure.body().items().size());
    var first = assertInstanceOf(Assertion.class, pure.body().items().get(0));
    assertInstanceOf(Binary.class, first.condition());
    assertTrue(first.message().isEmpty());
    assertEquals(new Span(3, 3, 3, 20), first.span());
    var second = assertInstanceOf(Assertion.class, pure.body().items().get(1));
    assertInstanceOf(Literal.class, second.message().orElseThrow());
    assertEquals(new Span(4, 3, 4, 20), second.span());

    var io = module.tests().get(1);
    assertTrue(io.io());
    assertEquals(TokenKind.STRING, io.name().kind());
    assertEquals("\"prints\"", io.name().value());
    assertEquals(new Span(7, 9, 7, 17), io.name().span());
    assertEquals(new Span(7, 1, 10, 2), io.span());
    var multiline = only(Assertion.class, io.body().items());
    assertInstanceOf(InterpolatedString.class, multiline.message().orElseThrow());
    assertEquals(new Span(8, 3, 9, 15), multiline.span());
  }

  @Test
  void parsesAssertionsInNestedBlocks() {
    var module =
        parse(
            """
        module m
        fn check(xs: List[Int]) {
          for x in xs {
            if x > 0 { assert x != 1, "unexpected value" }
          }
        }
        """);
    var body = only(Declaration.Function.class, module.declarations()).body();
    var loop = only(ForLoop.class, body.items());
    var cond = only(Conditional.class, loop.body().items());
    assertTrue(only(Assertion.class, cond.thenBranch().items()).message().isPresent());
  }

  @Test
  void existingExpressionEntryPointStillWorks() {
    assertTrue(Parser.parse("1 + 2").diagnostics().isEmpty());
    assertTrue(Parser.parse("if a { 1 } else { 2 }").diagnostics().isEmpty());
  }

  // ---- diagnostics ----

  private static List<com.thelivan.tlang.diag.Diagnostic> errors(String source) {
    var bag = new DiagnosticBag();
    Parser.parseModule("bad.tl", source, bag);
    assertFalse(bag.diagnostics().isEmpty());
    for (var d : bag.diagnostics()) {
      assertEquals(ErrorCode.E004_SYNTAX_ERROR, d.code());
      assertEquals("bad.tl", d.file());
    }
    return bag.diagnostics();
  }

  @Test
  void missingModuleHeaderIsReportedOnceAndParsingContinues() {
    var bag = new DiagnosticBag();
    var module = Parser.parseModule("bad.tl", "fn f() { 1 }\n", bag);
    assertEquals(1, bag.diagnostics().size());
    assertEquals("module", bag.diagnostics().getFirst().expected());
    assertEquals(new Span(1, 1, 1, 3), bag.diagnostics().getFirst().span());
    assertEquals(1, module.declarations().size());
  }

  @Test
  void reportsPreciseSpansAndRecoversAtNextDeclaration() {
    var diagnostics =
        errors(
            """
        module m
        record Bad { x Int }
        fn ok() { 1 }
        fn bad() -> { 1 }
        enum E { A }
        """);
    assertEquals(new Span(2, 16, 2, 19), diagnostics.getFirst().span());
    assertEquals(":", diagnostics.getFirst().expected());
    assertEquals("Int", diagnostics.getFirst().found());
    assertEquals(2, diagnostics.size(), diagnostics::toString);
    assertEquals(new Span(4, 13, 4, 14), diagnostics.get(1).span());
    assertEquals("type", diagnostics.get(1).expected());
  }

  @Test
  void importsAfterDeclarationsAreRejected() {
    var diagnostics = errors("module m\nrecord A { }\nimport std.io\n");
    assertEquals("declaration", diagnostics.getFirst().expected());
    assertEquals("import", diagnostics.getFirst().found());
  }

  @Test
  void unsupportedStatementSyntaxIsE004() {
    var diagnostics = errors("module m\nfn f() {\n  let = 1\n  let y = 2\n}\n");
    assertEquals("name", diagnostics.getFirst().expected());
    assertEquals(1, diagnostics.size(), diagnostics::toString);
  }

  @Test
  void matchArmErrorsAreLocalised() {
    var diagnostics =
        errors(
            """
        module m
        fn f(s: S) {
          match s {
            A(1) -> 1
            B -> 2
          }
        }
        """);
    assertEquals("binding", diagnostics.getFirst().expected());
    assertEquals(new Span(4, 7, 4, 8), diagnostics.getFirst().span());
    assertEquals(1, diagnostics.size(), diagnostics::toString);
  }

  @Test
  void truncatedInputTerminates() {
    for (String source :
        List.of(
            "module",
            "module m\nfn",
            "module m\nfn f(",
            "module m\nfn f() -> {",
            "module m\nenum E {",
            "module m\nrecord R { a:",
            "module m\nfn f() { match x {",
            "module m\nfn f() { if a {",
            "module m\nfn f() { if a { 1 } else",
            "module m\nfn f() { let x: List[",
            "module m\ntest",
            "module m\nio test",
            "module m\npub test",
            "module m\npub io test",
            "module m\ntest \"a\"",
            "module m\ntest \"a\" {",
            "module m\nfn f() { assert",
            "module m\nfn f() { assert true,")) {
      errors(source);
    }
  }

  @Test
  void rejectsPubTestsAndRecovers() {
    var bag = new DiagnosticBag();
    var module =
        Parser.parseModule(
            "bad.tl",
            """
            module m
            pub test "bad" {
              let x = 1
              let y = 2
            }
            test "good" { assert true }
            pub io test "bad io" {
              assert true
            }
            io test "good io" { assert true }
            """,
            bag);
    var diagnostics = bag.diagnostics();
    assertEquals(2, diagnostics.size(), diagnostics::toString);
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, diagnostics.get(0).code());
    assertEquals(new Span(2, 5, 2, 9), diagnostics.get(0).span());
    assertEquals("test", diagnostics.get(0).found());
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, diagnostics.get(1).code());
    assertEquals(new Span(7, 8, 7, 12), diagnostics.get(1).span());
    assertEquals("fn", diagnostics.get(1).expected());
    assertEquals("test", diagnostics.get(1).found());
    assertEquals(2, module.tests().size());
    assertEquals("\"good\"", module.tests().get(0).name().value());
    assertFalse(module.tests().get(0).io());
    assertEquals("\"good io\"", module.tests().get(1).name().value());
    assertTrue(module.tests().get(1).io());
  }

  @Test
  void rejectsInterpolatedTestNamesAndRecovers() {
    var bag = new DiagnosticBag();
    var module =
        Parser.parseModule(
            "bad.tl",
            """
            module m
            test "hello ${name}" {
              let a = 1
              let b = 2
            }
            test "good" { assert true }
            io test "${x}" {
              assert true
            }
            fn ok() { 1 }
            """,
            bag);
    var diagnostics = bag.diagnostics();
    assertEquals(2, diagnostics.size(), diagnostics::toString);
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, diagnostics.get(0).code());
    assertEquals(new Span(2, 6, 2, 7), diagnostics.get(0).span());
    assertEquals("string literal without interpolation", diagnostics.get(0).expected());
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, diagnostics.get(1).code());
    assertEquals(new Span(7, 9, 7, 10), diagnostics.get(1).span());
    assertEquals("string literal without interpolation", diagnostics.get(1).expected());
    assertEquals(1, module.tests().size());
    assertEquals("\"good\"", module.tests().getFirst().name().value());
    assertEquals(1, module.declarations().size());
    assertEquals("ok", module.declarations().getFirst().name().value());

    var unterminated = new DiagnosticBag();
    Parser.parseModule("bad.tl", "module m\ntest \"a ${x", unterminated);
    assertFalse(unterminated.diagnostics().isEmpty());
  }

  @Test
  void rejectsMalformedTestsAndAssertsAndRecovers() {
    var bag = new DiagnosticBag();
    var module =
        Parser.parseModule(
            "bad.tl",
            """
            module m
            test foo { assert true }
            io record R {}
            test "truncated msg" { assert true, }
            test "ok" {
              assert
              assert true, "a", "b"
              assert false
            }
            """,
            bag);
    var diagnostics = bag.diagnostics();
    assertEquals(5, diagnostics.size(), diagnostics::toString);
    assertEquals("test name", diagnostics.get(0).expected());
    assertEquals("fn or test", diagnostics.get(1).expected());
    assertEquals("expression", diagnostics.get(2).expected());
    assertEquals("}", diagnostics.get(2).found());
    assertEquals("expression", diagnostics.get(3).expected());
    assertEquals("NL", diagnostics.get(3).found());
    assertEquals("NL", diagnostics.get(4).expected());
    assertEquals(",", diagnostics.get(4).found());
    assertEquals(2, module.tests().size());
    assertInstanceOf(Assertion.class, module.tests().get(1).body().items().getLast());

    var standalone = Parser.parse("assert true");
    assertFalse(standalone.diagnostics().isEmpty());
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, standalone.diagnostics().getFirst().code());
  }

  @Test
  void junkTerminatesWithoutRepeatingTheSameError() {
    errors("module m\n) ) ) }\n}}} fn\n");
    errors("module m\nfn f() { ) ] } } }\nfn g() { 1 }\n");
    errors("module m\nenum E { ) , , }\n");
    errors("module m\nrecord R { , , a: Int, , }\n");
  }

  @Test
  void deepNestingIsReportedOnceAndTerminates() {
    String source = "module m\nfn f() " + "{ if a ".repeat(5000);
    var diagnostics = errors(source);
    assertEquals(1, diagnostics.size(), diagnostics::toString);
    assertEquals("shallower nesting", diagnostics.getFirst().expected());
    errors("module m\nrecord R { a: " + "List[".repeat(5000));
  }

  @Test
  void lexicalErrorsAreReportedByTheLexerNotRepeated() {
    var bag = new DiagnosticBag();
    Parser.parseModule("bad.tl", "module m\nfn f() { 1; }\n", bag);
    assertEquals(ErrorCode.E003_SEMICOLON_FORBIDDEN, bag.diagnostics().getFirst().code());
  }

  // ---- standalone declarations ----

  private static Declaration parseDecl(String source) {
    var bag = new DiagnosticBag();
    var decl = Parser.parseDeclaration("decl.tl", source, bag);
    assertTrue(bag.diagnostics().isEmpty(), () -> bag.diagnostics().toString());
    return decl.orElseThrow();
  }

  @Test
  void parsesStandaloneDeclarationsWithCommentsAndTrueSpans() {
    var fn =
        assertInstanceOf(
            Declaration.Function.class,
            parseDecl(
                """
                // leading comment

                pub io fn clamp(x: Int) -> Int
                  requires x >= 0
                  ensures result >= 0
                {
                  x
                }
                /* trailing */

                """));
    assertTrue(fn.exported());
    assertTrue(fn.io());
    assertEquals("clamp", fn.name().value());
    assertEquals(new Span(3, 11, 3, 16), fn.name().span());
    assertEquals(new Span(4, 12, 4, 18), fn.requires().getFirst().span());
    assertEquals(new Span(5, 11, 5, 22), fn.ensures().getFirst().span());
    assertEquals(new Span(3, 1, 8, 2), fn.span());

    assertInstanceOf(Declaration.Struct.class, parseDecl("pub record Point { x: Int }"));
    assertInstanceOf(Declaration.Sum.class, parseDecl("enum Color { Red }"));
    assertInstanceOf(Declaration.Const.class, parseDecl("pub let LIMIT: Int = 10"));
  }

  @Test
  void rejectsNonDeclarationsAndTrailingTokensAtTheirOriginalPositions() {
    invalidDeclaration("", ErrorCode.E004_SYNTAX_ERROR, new Span(1, 1, 1, 1));
    invalidDeclaration(
        "// comment\n\n/* block */\n", ErrorCode.E004_SYNTAX_ERROR, new Span(4, 1, 4, 1));
    invalidDeclaration("module app\nfn f() {}", ErrorCode.E004_SYNTAX_ERROR, new Span(1, 1, 1, 7));
    invalidDeclaration("import std.io", ErrorCode.E004_SYNTAX_ERROR, new Span(1, 1, 1, 7));
    invalidDeclaration("test \"t\" {}", ErrorCode.E004_SYNTAX_ERROR, new Span(1, 1, 1, 5));
    invalidDeclaration("io test \"t\" {}", ErrorCode.E004_SYNTAX_ERROR, new Span(1, 4, 1, 8));
    invalidDeclaration("fn a() {}\n\nfn b() {}", ErrorCode.E004_SYNTAX_ERROR, new Span(3, 1, 3, 3));
    invalidDeclaration(
        "fn a() { 1 } fn b() {}", ErrorCode.E004_SYNTAX_ERROR, new Span(1, 14, 1, 16));
    invalidDeclaration("let X: Int = 1 extra", ErrorCode.E004_SYNTAX_ERROR, new Span(1, 16, 1, 21));
  }

  @Test
  void standaloneDeclarationRetainsLexicalAndRecoveredErrors() {
    invalidDeclaration("fn f() { 1; }", ErrorCode.E003_SEMICOLON_FORBIDDEN, new Span(1, 11, 1, 12));
    invalidDeclaration(
        "fn f() -> Str { \"\\q\" }", ErrorCode.E001_UNEXPECTED_CHAR, new Span(1, 18, 1, 20));
    invalidDeclaration("fn f() { 1 }\n;", ErrorCode.E003_SEMICOLON_FORBIDDEN, new Span(2, 1, 2, 2));
    invalidDeclaration("record Bad { x Int }", ErrorCode.E004_SYNTAX_ERROR, new Span(1, 16, 1, 19));

    var bag = new DiagnosticBag();
    assertTrue(Parser.parseDeclaration("decl.tl", "fn a() {}\nfn b() { 2; }", bag).isEmpty());
    assertEquals(2, bag.diagnostics().size());
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, bag.diagnostics().getFirst().code());
    assertEquals(ErrorCode.E003_SEMICOLON_FORBIDDEN, bag.diagnostics().getLast().code());
  }

  private static void invalidDeclaration(String source, ErrorCode code, Span span) {
    var bag = new DiagnosticBag();
    assertTrue(Parser.parseDeclaration("decl.tl", source, bag).isEmpty(), source);
    assertEquals(1, bag.diagnostics().size(), () -> bag.diagnostics().toString());
    assertEquals(code, bag.diagnostics().getFirst().code(), source);
    assertEquals(span, bag.diagnostics().getFirst().span(), source);
  }
}
