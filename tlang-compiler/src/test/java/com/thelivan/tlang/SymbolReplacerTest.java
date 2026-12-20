package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E101_UNKNOWN_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.Span;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class SymbolReplacerTest {
  @TempDir Path root;

  @Test
  void preservesSurroundingBytesWithUnicodeAndCrLf() throws IOException {
    var file = root.resolve("demo.tl");
    String prefix = "module demo\r\n/* 🍏 */ ";
    String suffix = " // keep\r\ntest \"works\" { assert label() == \"🍐\" }";
    Files.writeString(file, prefix + "fn label() -> Str { \"🍎\" }" + suffix);
    String updated = "fn label() -> Str\n  ensures result != \"\"\n{ \"🍐\" }";
    assertEquals(List.of(), SymbolReplacer.replace(file, "demo::label", updated + "\n"));
    assertEquals(prefix + updated.replace("\n", "\r\n") + suffix, Files.readString(file));
    assertEquals(List.of(), Tlang.check(file));
  }

  @Test
  void replacesTypesAndConstantsWhileOtherDeclarationsHaveTypeErrors() throws IOException {
    var file = root.resolve("demo.tl");
    Files.writeString(
        file,
        """
        module demo
        record Point { x: Int }
        enum Color { Green }
        let count: Int = 1
        fn read() -> Int { count }
        """);
    assertEquals(List.of(), SymbolReplacer.replace(root, "demo::Point", "record Point { y: Int }"));
    assertEquals(List.of(), SymbolReplacer.replace(root, "demo::Color", "enum Color { Red }"));
    assertEquals(
        List.of(), SymbolReplacer.replace(root, "demo::count", "let count: Str = \"one\""));
    assertEquals(
        List.of(), SymbolReplacer.replace(root, "demo::read", "fn read() -> Str { count }"));
    assertEquals(
        """
        module demo
        record Point { y: Int }
        enum Color { Red }
        let count: Str = "one"
        fn read() -> Str { count }
        """,
        Files.readString(file));
    assertEquals(List.of(), Tlang.check(root));
  }

  @Test
  void refusesAmbiguousOrUnparseableOriginalAndWrongModule() throws IOException {
    var file = root.resolve("demo.tl");
    String update = "fn f() { assert true }";
    String duplicate = "module demo\nfn f() {}\nfn f() {}";
    Files.writeString(file, duplicate);
    var error = SymbolReplacer.replace(file, "demo::f", update).getFirst();
    assertEquals(E104_DUPLICATE_DECLARATION, error.code());
    assertEquals(new Span(3, 4, 3, 5), error.span());
    assertEquals(duplicate, Files.readString(file));
    String broken = "module demo\nfn f() {}\nfn bad(";
    Files.writeString(file, broken);
    assertEquals(
        E004_SYNTAX_ERROR, SymbolReplacer.replace(root, "demo::f", update).getFirst().code());
    assertEquals(broken, Files.readString(file));
    String wrong = "module other\nfn f() {}";
    Files.writeString(file, wrong);
    assertEquals(
        E101_UNKNOWN_SYMBOL, SymbolReplacer.replace(root, "demo::f", update).getFirst().code());
    assertEquals(wrong, Files.readString(file));
  }

  @Test
  @EnabledOnOs({OS.LINUX, OS.MAC})
  void refusesTargetsOutsideTheSourceRoot() throws IOException {
    var project = Files.createDirectory(root.resolve("src"));
    var external = Files.createDirectory(root.resolve("external"));
    Files.createSymbolicLink(project.resolve("app"), external);
    var file = external.resolve("main.tl");
    String original = "module app.main\nfn f() {}";
    Files.writeString(file, original);
    assertThrows(
        IOException.class,
        () -> SymbolReplacer.replace(project, "app.main::f", "fn f() { assert true }"));
    assertEquals(original, Files.readString(file));
    assertThrows(
        IllegalArgumentException.class,
        () -> SymbolReplacer.replace(project, "../external/main::f", "fn f() {}"));
  }

  @Test
  void staleWriteKeepsTheNewerEditAndCleansUp() throws IOException {
    var file = root.resolve("demo.tl");
    String current = "module demo\nfn f() {}";
    Files.writeString(file, current);
    assertThrows(IOException.class, () -> new SourceEdit(file, "old", "new").writeAtomically());
    assertEquals(current, Files.readString(file));
    try (var files = Files.list(root)) {
      assertEquals(List.of(file), files.toList());
    }
  }

  @Test
  @EnabledOnOs({OS.LINUX, OS.MAC})
  void preservesPermissionsAndDoesNotReplaceLinks() throws IOException {
    var file = root.resolve("demo.tl");
    Files.writeString(file, "module demo\nfn f() {}");
    var permissions = PosixFilePermissions.fromString("rw-r-----");
    Files.setPosixFilePermissions(file, permissions);
    assertEquals(List.of(), SymbolReplacer.replace(file, "demo::f", "fn f() { assert true }"));
    assertEquals(permissions, Files.getPosixFilePermissions(file));
    var link = Files.createSymbolicLink(root.resolve("link.tl"), file);
    assertThrows(IOException.class, () -> SymbolReplacer.replace(link, "demo::f", "fn f() {}"));
    assertTrue(Files.isSymbolicLink(link));
    assertEquals("module demo\nfn f() { assert true }", Files.readString(file));
  }
}
