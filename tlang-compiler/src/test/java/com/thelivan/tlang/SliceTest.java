package com.thelivan.tlang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.ErrorCode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SliceTest {
  @TempDir Path root;

  @Test
  void followsResolvedCallsAcrossModulesAndIncludesOnlyDirectTests() throws IOException {
    Files.writeString(
        root.resolve("maths.tl"),
        """
        module maths
        pub fn doubleIt(x: Int) -> Int { x * 2 }
        pub fn other() -> Int { 42 }
        """);
    Files.writeString(
        root.resolve("app.tl"),
        """
        module app
        import maths.{doubleIt, other}
        import std.str
        fn checkValue() -> Int { 20 |> doubleIt() }
        fn unrelated() -> Int { other() }
        test "direct" { assert str.fromInt(doubleIt(4)) == "8" }
        test "indirect" { assert checkValue() == 40 }
        """);
    Files.writeString(
        root.resolve("noise.tl"),
        """
        module noise
        fn doubleIt() -> Str { "maths::doubleIt" }
        test "same spelling" { assert doubleIt() == "maths::doubleIt" }
        """);
    var modules = slice("maths::doubleIt", 0);
    assertEquals(
        List.of("app", "maths"), modules.stream().map(SourceContext.Module::name).toList());
    var app = modules.getFirst();
    assertEquals(List.of("import maths.{doubleIt}", "import std.str"), app.imports());
    assertTrue(app.declarations().isEmpty());
    assertEquals(List.of("direct"), app.tests().stream().map(SourceContext.Test::name).toList());
    var caller = slice("app::checkValue", 0);
    assertEquals(List.of("import maths.{doubleIt}"), caller.getFirst().imports());
    assertEquals(
        "pub fn doubleIt(x: Int) -> Int", caller.getLast().declarations().getFirst().source());
  }

  @Test
  void closesOverRecursiveTypesAndContractsWithoutExpandingHiddenBodies() throws IOException {
    Files.writeString(
        root.resolve("tree.tl"),
        """
        module tree
        record Node { children: List[Node], data: Data }
        enum Data { Empty }
        fn allowed(n: Int) -> Bool { n >= 0 }
        let limit: Int = 100
        fn hidden() -> Int { 7 }
        fn count(_node: Node) -> Int
          ensures allowed(result) && result < limit
        { hidden() }
        fn root(x: Node) -> Int { count(x) }
        """);
    var items = slice("tree::root", 0).getFirst().declarations();
    assertEquals(
        List.of("Node", "Data", "allowed", "limit", "count", "root"),
        items.stream().map(SourceContext.Item::name).toList());
    assertTrue(items.get(4).source().contains("ensures allowed(result)"));
    assertFalse(items.get(4).source().contains("hidden()"));
    assertEquals(
        "let limit: Int = 100",
        slice("tree::limit", 0).getFirst().declarations().getFirst().source());
  }

  @Test
  void terminatesOnMutualRecursionAndExpandsEachBodyOnce() throws IOException {
    Files.writeString(
        root.resolve("cycle.tl"),
        """
        module cycle
        fn even(n: Int) -> Bool { if n == 0 { true } else { odd(n - 1) } }
        fn odd(n: Int) -> Bool { if n == 0 { false } else { even(n - 1) } }
        """);
    var items = slice("cycle::odd", Integer.MAX_VALUE).getFirst().declarations();
    assertEquals(2, items.size());
    assertTrue(items.getFirst().source().contains("odd(n - 1)"));
    assertTrue(items.getLast().source().contains("even(n - 1)"));
  }

  @Test
  void bothCommandsUseCheckDiagnosticsAndPreserveWarnings() throws IOException {
    var file = root.resolve("file.tl");
    Files.writeString(file, "module demo\nfn f() { missing() }");
    var errors = Tlang.check(file);
    assertEquals(ErrorCode.E101_UNKNOWN_SYMBOL, errors.getFirst().code());
    assertEquals(errors, SourceContext.outline(file, true).diagnostics());
    assertEquals(errors, SourceContext.slice(file, "demo::f", 0).diagnostics());
    Files.writeString(file, "module demo\nfn f() { todo() }");
    var slice = SourceContext.slice(file, "demo::f", 0);
    assertEquals(ErrorCode.W401, slice.diagnostics().getFirst().code());
    assertEquals(
        "fn f() { todo() }", slice.modules().getFirst().declarations().getFirst().source());
  }

  private List<SourceContext.Module> slice(String selector, int depth) throws IOException {
    var context = SourceContext.slice(root, selector, depth);
    assertEquals(List.of(), context.diagnostics());
    return context.modules();
  }
}
