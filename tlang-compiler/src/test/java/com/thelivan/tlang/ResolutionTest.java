package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E101_UNKNOWN_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E204_NON_EXHAUSTIVE_MATCH;
import static com.thelivan.tlang.diag.ErrorCode.E210_NOT_HASHABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.Span;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResolutionTest {
  @TempDir Path root;
  @TempDir Path output;

  private void source(String module, String body) throws IOException {
    Path file = root.resolve(module.replace('.', '/') + ".tl");
    Files.createDirectories(file.getParent());
    Files.writeString(file, "module " + module + "\n" + body + "\n");
  }

  @Test
  void resolvesFieldsOfImportedConstants() throws IOException {
    source(
        "lib.util",
        """
        pub record Config { x: Int }
        pub let config: Config = Config { x: 42 }
        """);
    source(
        "app.main",
        """
        import lib.util
        pub fn f() -> Int { util.config.x }
        """);
    assertEquals(List.of(), Tlang.build(root, output));
  }

  @Test
  void reportsBothOwnersWhenTypesHaveTheSameName() throws IOException {
    source("lib.a", "pub record Item { x: Int }");
    source("lib.b", "pub record Item { x: Int }");
    source("app.main", "import lib.a\nimport lib.b\nfn f(v: List[a.Item]) -> List[b.Item] { v }");
    var error = Tlang.check(root).getFirst();
    assertEquals(E202_TYPE_MISMATCH, error.code());
    assertEquals("List[lib.a.Item]", error.found());
    assertEquals("List[lib.b.Item]", error.expected());
  }

  @Test
  void requiresTheRightPatternOwnerAndSuggestsAQualifiedArm() throws IOException {
    source("lib.util", "pub enum Kind { Good }");
    String header = "import lib.util\nenum Kind { Bad }\nfn f(v: util.Kind) -> Str { match v { ";
    source("app.main", header + "Kind.Good -> \"wrong\" } }");
    var errors = Tlang.check(root);
    assertEquals(E101_UNKNOWN_SYMBOL, errors.getFirst().code());
    var missing =
        errors.stream()
            .filter(d -> d.code() == E204_NON_EXHAUSTIVE_MATCH)
            .findFirst()
            .orElseThrow();
    assertEquals(List.of("util.Kind.Good"), missing.candidates());
    assertTrue(
        missing.suggestedFixes().getFirst().edit().replacement().contains("util.Kind.Good ->"));
    source("app.main", header + "util.Kind.Good -> \"ok\" } }");
    assertEquals(List.of(), Tlang.build(root, output));
    source(
        "app.main", "import lib.util.{Kind}\nfn f(v: Kind) -> Int { match v { Kind.Good -> 1 } }");
    assertEquals(List.of(), Tlang.build(root, output));
  }

  @Test
  void infersEmptyContainersThroughSelectiveImports() throws IOException {
    source(
        "app.maps",
        "import std.map.{put, empty, len}\nfn f() -> Int { len(put(empty(), \"a\", 1)) }");
    source("app.sets", "import std.set.{add, empty, len}\nfn f() -> Int { len(add(empty(), 1)) }");
    source(
        "app.local",
        "import std.set\nfn empty() -> Set[Int] { set.empty() }\nfn f() -> Int { set.len(set.add(empty(), 1)) }");
    assertEquals(List.of(), Tlang.build(root, output));
  }

  @Test
  void infersBothParametersOfAnEmptyMapFromGet() throws IOException {
    source(
        "app.main",
        """
        import std.map.{get, empty}
        fn f() -> Option[Int] { get(empty(), "a") }
        fn g() -> Option[Int] { get(#{}, "a") }
        """);
    assertEquals(List.of(), Tlang.build(root, output));
    source("app.main", "import std.map\nfn f() -> Option[Int] { map.get(#{}, 1.5) }");
    assertEquals(E210_NOT_HASHABLE, Tlang.check(root).getFirst().code());
  }

  @Test
  void rejectsTopLevelReturnBeforeGeneratingJava() {
    var errors = Tlang.check("demo.tl", "module demo\nlet a: Int = { return }");
    assertEquals(1, errors.size());
    assertEquals(E004_SYNTAX_ERROR, errors.getFirst().code());
    assertEquals(new Span(2, 16, 2, 22), errors.getFirst().span());
  }
}
