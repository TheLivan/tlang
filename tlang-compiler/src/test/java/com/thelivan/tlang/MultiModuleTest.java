package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E103_PRIVATE_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E105_CYCLIC_IMPORT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.Span;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MultiModuleTest {
  private static void write(Path root, String relative, String source) throws IOException {
    Path file = root.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, source);
  }

  private static void writeProject(Path root) throws IOException {
    write(
        root,
        "app/tax.tl",
        """
        module app.tax

        pub let RATE: Int = 20

        pub record Item { price: Int, name: Str }

        pub enum Kind {
          Standard
          Discount(percent: Int)
        }

        pub fn calcVat(amount: Int) -> Int {
          amount * RATE / 100
        }

        pub fn apply(item: Item, kind: Kind) -> Item {
          match kind {
            Kind.Standard -> item
            Kind.Discount(p) -> item with { price: item.price - (item.price * p) / 100 }
          }
        }
        """);
    write(
        root,
        "app/main.tl",
        """
        module app.main

        import std.io
        import app.tax
        import app.tax.{calcVat, Item, RATE}

        pub let DOUBLE_BASE: Int = BASE * 2
        pub let BASE: Int = 1000

        pub fn doubled() -> Int { DOUBLE_BASE }

        pub fn total() -> Int {
          let original = tax.Item { price: BASE, name: "widget" }
          let discounted = tax.apply(original, tax.Kind.Discount(10))
          let direct = Item { price: discounted.price, name: "direct" }
          let updated = direct with { price: vat(calcVat(direct.price)) }
          discounted.price + updated.price
        }

        fn vat(amount: Int) -> Int {
          amount + tax.calcVat(amount)
        }

        pub fn constants() -> Int {
          BASE + RATE + tax.RATE
        }

        fn describe(kind: tax.Kind) -> Str {
          match kind {
            tax.Kind.Standard -> "standard"
            tax.Kind.Discount(p) -> "discount ${p}"
          }
        }

        pub fn label() -> Str {
          describe(tax.Kind.Standard)
        }

        pub io fn main() {
          io.println("${total()} ${label()} ${constants()}")
        }
        """);
  }

  @Test
  void checksBuildsAndRunsMultiModuleProject(@TempDir Path root, @TempDir Path output)
      throws Exception {
    writeProject(root);

    assertEquals(List.of(), Tlang.check(root));

    var build = Tlang.buildPath(root, output);
    assertEquals(List.of(), build.diagnostics());
    assertEquals(Optional.of("app.main"), build.mainClass());
    assertTrue(Files.isRegularFile(output.resolve("sources/app/tax.java")));
    assertTrue(Files.isRegularFile(output.resolve("sources/app/tax.java.map.tsv")));
    assertTrue(Files.isRegularFile(output.resolve("sources/app/main.java")));
    assertTrue(Files.isRegularFile(output.resolve("sources/app/main.java.map.tsv")));
    assertTrue(Files.isRegularFile(output.resolve("app/tax.class")));
    assertTrue(Files.isRegularFile(output.resolve("app/main.class")));

    try (var loader =
        new URLClassLoader(
            new URL[] {output.toUri().toURL()}, Thread.currentThread().getContextClassLoader())) {
      var main = loader.loadClass("app.main");
      assertEquals(1116L, main.getMethod("total").invoke(null));
      assertEquals(1040L, main.getMethod("constants").invoke(null));
      assertEquals(2000L, main.getMethod("doubled").invoke(null));
      assertEquals("standard", main.getMethod("label").invoke(null));
    }
  }

  @Test
  void rejectsPrivateSymbolsWithE103(@TempDir Path root) throws IOException {
    write(
        root,
        "lib/util.tl",
        """
        module lib.util
        let SECRET: Int = 1
        record Hidden { x: Int }
        fn hidden() -> Int { SECRET }
        pub fn ok() -> Int { 1 }
        """);

    write(
        root,
        "app/main.tl",
        """
        module app.main
        import lib.util
        pub fn f() -> Int { util.hidden() }
        """);
    var call = Tlang.check(root);
    assertEquals(1, call.size(), call.toString());
    assertEquals(E103_PRIVATE_SYMBOL, call.getFirst().code());
    assertEquals(new Span(3, 26, 3, 32), call.getFirst().span());

    Files.delete(root.resolve("app/main.tl"));
    write(
        root,
        "app/main.tl",
        """
        module app.main
        import lib.util.{hidden}
        pub fn f() -> Int { hidden() }
        """);
    var direct = Tlang.check(root);
    assertEquals(1, direct.size(), direct.toString());
    assertEquals(E103_PRIVATE_SYMBOL, direct.getFirst().code());
    assertEquals(new Span(2, 18, 2, 24), direct.getFirst().span());

    Files.delete(root.resolve("app/main.tl"));
    write(
        root,
        "app/main.tl",
        """
        module app.main
        import lib.util
        pub fn f(h: util.Hidden) -> Int { 1 }
        """);
    var annotation = Tlang.check(root);
    assertEquals(1, annotation.size(), annotation.toString());
    assertEquals(E103_PRIVATE_SYMBOL, annotation.getFirst().code());
    assertEquals(new Span(3, 18, 3, 24), annotation.getFirst().span());
  }

  @Test
  void rejectsCyclicImportsWithE105(@TempDir Path root) throws IOException {
    write(root, "a.tl", "module a\nimport b\npub fn f() -> Int { 1 }\n");
    write(root, "b.tl", "module b\nimport a\npub fn g() -> Int { 2 }\n");
    List<Diagnostic> two = Tlang.check(root);
    assertEquals(1, two.size(), two.toString());
    assertEquals(E105_CYCLIC_IMPORT, two.getFirst().code());
    assertEquals(new Span(2, 8, 2, 9), two.getFirst().span());
    assertTrue(two.getFirst().message().contains("a -> b -> a"), two.getFirst().message());

    Files.delete(root.resolve("a.tl"));
    Files.delete(root.resolve("b.tl"));
    write(root, "x.tl", "module x\nimport y\npub fn x() -> Int { 1 }\n");
    write(root, "y.tl", "module y\nimport z\npub fn y() -> Int { 2 }\n");
    write(root, "z.tl", "module z\nimport x\npub fn z() -> Int { 3 }\n");
    List<Diagnostic> three = Tlang.check(root);
    assertEquals(1, three.size(), three.toString());
    assertEquals(E105_CYCLIC_IMPORT, three.getFirst().code());
    assertEquals(new Span(2, 8, 2, 9), three.getFirst().span());
    assertTrue(three.getFirst().message().contains("x -> y -> z -> x"), three.getFirst().message());
  }

  @Test
  void reportsModulePathMismatch(@TempDir Path root) throws IOException {
    write(root, "app/tax.tl", "module app.wrong\npub fn f() -> Int { 1 }\n");
    List<Diagnostic> diagnostics = Tlang.check(root);
    assertEquals(1, diagnostics.size(), diagnostics.toString());
    assertEquals(E004_SYNTAX_ERROR, diagnostics.getFirst().code());
    assertEquals(new Span(1, 8, 1, 17), diagnostics.getFirst().span());
    assertTrue(diagnostics.getFirst().message().contains("does not match path"));
  }

  @Test
  void checksConstantsArePureAndImmutableAndImportsAreUsed(@TempDir Path root) throws IOException {
    write(
        root,
        "m.tl",
        """
        module m
        io fn side() -> Int { 1 }
        pub let BAD: Int = side()
        pub let RATE: Int = 1
        pub fn f() -> Int {
          RATE = 2
          RATE
        }
        """);
    var diagnostics = Tlang.check(root);
    assertEquals(2, diagnostics.size(), diagnostics.toString());
    assertEquals(
        List.of(
            com.thelivan.tlang.diag.ErrorCode.E301_IMPURE_CALL,
            com.thelivan.tlang.diag.ErrorCode.E304_ASSIGN_TO_IMMUTABLE),
        diagnostics.stream().map(Diagnostic::code).toList());

    Files.delete(root.resolve("m.tl"));
    write(root, "lib/util.tl", "module lib.util\npub fn ok() -> Int { 1 }\n");
    write(
        root,
        "app/main.tl",
        """
        module app.main
        import lib.util.{ok}
        pub fn f() -> Int { 1 }
        """);
    var unused = Tlang.check(root);
    assertEquals(1, unused.size(), unused.toString());
    assertEquals(com.thelivan.tlang.diag.ErrorCode.E108_UNUSED_IMPORT, unused.getFirst().code());
    assertEquals(new Span(2, 18, 2, 20), unused.getFirst().span());
  }

  @Test
  void checksTwentyModuleProjectQuickly(@TempDir Path root) throws IOException {
    for (int i = 0; i < 20; i++) {
      String name = String.format("perf.m%02d", i);
      String source;
      if (i == 0) {
        source = "module " + name + "\npub fn value() -> Int { 0 }\n";
      } else {
        String previous = String.format("m%02d", i - 1);
        source =
            "module "
                + name
                + "\nimport perf."
                + previous
                + "\npub fn value() -> Int { "
                + previous
                + ".value() + "
                + i
                + " }\n";
      }
      write(root, "perf/m" + String.format("%02d", i) + ".tl", source);
    }
    assertEquals(List.of(), Tlang.check(root));
    long start = System.nanoTime();
    assertEquals(List.of(), Tlang.check(root));
    long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
    assertTrue(elapsedMs < 500L, "Expected check under 500 ms, took " + elapsedMs + " ms");
  }
}
