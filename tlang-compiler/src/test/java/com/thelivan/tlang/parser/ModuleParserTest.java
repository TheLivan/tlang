package com.thelivan.tlang.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.ast.Binding;
import com.thelivan.tlang.ast.Block;
import com.thelivan.tlang.ast.Call;
import com.thelivan.tlang.ast.Conditional;
import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.Match;
import com.thelivan.tlang.ast.Name;
import com.thelivan.tlang.ast.RecordLiteral;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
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
        List.of("std.io", "std.math"), module.imports().stream().map(t -> t.value()).toList());
    assertEquals(new Span(2, 8, 2, 14), module.imports().getFirst().span());
    assertTrue(module.declarations().isEmpty());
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
    assertInstanceOf(Block.class, rect.body());
    assertEquals("_", match.arms().get(3).variant().value());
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
  void copiesCollectionsDefensively() {
    var names = new java.util.ArrayList<com.thelivan.tlang.lexer.Token>();
    var module = new SourceModule("m", names, List.of());
    names.add(new com.thelivan.tlang.lexer.Token(TokenKind.IDENT, "x", new Span(1, 1, 1, 2)));
    assertTrue(module.imports().isEmpty());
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
            "module m\nfn f() { let x: List[")) {
      errors(source);
    }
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
}
