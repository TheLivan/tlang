package com.thelivan.tlang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import tlang.runtime.Option;
import tlang.runtime.TPanicException;

class JavaEmitterRegressionTest {
  @TempDir Path output;

  @Test
  void stopsAtFirstDivergingOperand() throws Exception {
    String source =
        """
        module demo
        fn sum(a: Int, b: Int) -> Int { a + b }
        pub fn right() -> Int { 1 + panic("right") }
        pub fn left() -> Int { panic("left") + 1 }
        pub fn arg() -> Int { sum(panic("arg"), 1 / 0) }
        pub fn nested() -> Int { sum(1, { return 42 }) }
        pub fn condition() -> Int { if panic("condition") { 1 } else { 2 } }
        pub fn loop() { while panic("loop") {} }
        pub fn list() {
          let _ = if true { [panic("list")] } else { [panic("else")] }
        }
        pub fn both(flag: Bool) -> Int {
          1 + if flag { 2 + panic("both") } else { sum(1, { return 7 }) }
        }
        """;
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    try (var loader = loader()) {
      var demo = loader.loadClass("demo");
      for (String name : List.of("left", "right", "arg", "condition", "loop", "list")) {
        assertPanic(name, () -> demo.getMethod(name).invoke(null));
      }
      assertEquals(42L, demo.getMethod("nested").invoke(null));
      assertEquals(7L, demo.getMethod("both", boolean.class).invoke(null, false));
    }
  }

  @Test
  void evaluatesOnlyTheSelectedBranch() throws Exception {
    String source =
        """
        module demo
        pub fn and(flag: Bool) -> Bool { flag && (1 == panic("and")) }
        pub fn or(flag: Bool) -> Bool { flag || panic("or") }
        pub fn branch(flag: Bool) -> Int { 1 + if flag { 2 } else { 3 + panic("branch") } }
        pub fn guarded(x: Option[Int]) -> Int {
          match x {
            Some(_) if panic("guard") -> 1
            _ -> 2
          }
        }
        """;
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    try (var loader = loader()) {
      var demo = loader.loadClass("demo");
      assertEquals(false, demo.getMethod("and", boolean.class).invoke(null, false));
      assertEquals(true, demo.getMethod("or", boolean.class).invoke(null, true));
      assertEquals(3L, demo.getMethod("branch", boolean.class).invoke(null, true));
      assertPanic("and", () -> demo.getMethod("and", boolean.class).invoke(null, true));
      assertPanic("or", () -> demo.getMethod("or", boolean.class).invoke(null, false));
      assertPanic("branch", () -> demo.getMethod("branch", boolean.class).invoke(null, false));
      var guarded = demo.getMethod("guarded", Option.class);
      assertEquals(2L, guarded.invoke(null, new Option.None<>()));
      assertPanic("guard", () -> guarded.invoke(null, new Option.Some<>(1L)));
    }
  }

  @Test
  void panicDuringConstantInitializationCompilesAndFailsAtClassInitialization() throws Exception {
    String source = "module demo\npub let a: Int = panic(\"oops\")";
    assertEquals(List.of(), Tlang.build("demo.tl", source, output));
    try (var loader = loader()) {
      var field = loader.loadClass("demo").getField("a");
      var failure = assertThrows(ExceptionInInitializerError.class, () -> field.get(null));
      assertEquals(
          "oops", assertInstanceOf(TPanicException.class, failure.getCause()).getMessage());
    }
  }

  @Test
  void initializesImportedConstantsBeforeEvaluatingLaterArguments(@TempDir Path root)
      throws Exception {
    var app = Files.createDirectory(root.resolve("app"));
    Files.writeString(
        app.resolve("lib.tl"), "module app.lib\npub let first: Int = panic(\"first\")");
    Files.writeString(
        app.resolve("main.tl"),
        """
        module app.main
        import app.lib
        import app.lib.{first}
        fn take(_a: Int, _b: Int) {}
        pub fn qualified() { take(lib.first, panic("second")) }
        pub fn direct() { take(first, panic("second")) }
        """);
    assertEquals(List.of(), Tlang.build(root, output));
    for (String name : List.of("qualified", "direct")) {
      try (var loader = loader()) {
        var method = loader.loadClass("app.main").getMethod(name);
        var failure = assertThrows(InvocationTargetException.class, () -> method.invoke(null));
        var init = assertInstanceOf(ExceptionInInitializerError.class, failure.getCause());
        assertEquals(
            "first", assertInstanceOf(TPanicException.class, init.getCause()).getMessage());
      }
    }
  }

  @Test
  void localNamesDoNotHidePackagesOrRenamePublicFields(@TempDir Path root) throws Exception {
    var app = Files.createDirectory(root.resolve("app"));
    Files.writeString(app.resolve("math.tl"), "module app.math\npub fn value() -> Int { 42 }");
    Files.writeString(
        app.resolve("main.tl"),
        """
        module app.main
        import app.math
        pub record Box { app: Int }
        pub fn f(app: Int) -> Box { Box { app: app + math.value() } }
        pub fn local() -> Int {
          var app = 1
          app = app + math.value()
          app
        }
        """);
    assertEquals(List.of(), Tlang.build(root, output));
    try (var loader = loader()) {
      var main = loader.loadClass("app.main");
      var box = main.getMethod("f", long.class).invoke(null, 2L);
      assertEquals(44L, box.getClass().getMethod("app").invoke(box));
      assertEquals(43L, main.getMethod("local").invoke(null));
    }
  }

  private static void assertPanic(String message, Executable call) {
    var thrown = assertThrows(InvocationTargetException.class, call);
    assertEquals(message, assertInstanceOf(TPanicException.class, thrown.getCause()).getMessage());
  }

  private URLClassLoader loader() throws IOException {
    return new URLClassLoader(
        new URL[] {output.toUri().toURL()}, Thread.currentThread().getContextClassLoader());
  }
}
