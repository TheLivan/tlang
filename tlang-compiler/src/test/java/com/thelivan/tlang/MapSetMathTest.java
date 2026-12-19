package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E201_TYPE_ANNOTATION_NEEDED;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E203_WRONG_ARITY;
import static com.thelivan.tlang.diag.ErrorCode.E210_NOT_HASHABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tlang.runtime.Option;
import tlang.runtime.Result;
import tlang.runtime.TList;
import tlang.runtime.TMap;
import tlang.runtime.TSet;

class MapSetMathTest {
  @TempDir Path output;

  @Test
  void checksMapSetAndMathCalls() {
    ok(
        """
        import std.map
        import std.set
        import std.math
        fn useMap(m: Map[Str, Int]) -> Option[Int] {
          let empty: Map[Str, Int] = map.empty()
          let keys: List[Str] = map.keys(m)
          let values: List[Int] = map.values(m)
          let _ = map.len(m)
          let _ = map.containsKey(m, "a")
          let removed: Map[Str, Int] = map.remove(m, "a")
          let updated: Map[Str, Int] = map.put(m, "a", 1)
          let inferred = map.put(#{}, "b", 2)
          let inferredEmpty = map.put(map.empty(), "c", 3)
          let literal: Map[Int, Str] = #{1: "a", 2: "b"}
          let _ = map.values(literal)
          let _ = empty
          let _ = keys
          let _ = values
          let _ = removed
          let _ = inferred
          let _ = inferredEmpty
          map.get(updated, "a")
        }
        fn useSet(xs: List[Int]) -> Set[Int] {
          let empty: Set[Int] = set.empty()
          let fromList: Set[Int] = set.of(xs)
          let added: Set[Int] = set.add(fromList, 1)
          let inferred = set.add(set.empty(), 2)
          let removed: Set[Int] = set.remove(added, 2)
          let _ = set.contains(removed, 1)
          let _ = set.len(removed)
          let _: List[Int] = set.toList(removed)
          let _ = empty
          let _ = inferred
          removed
        }
        fn useMath(n: Int, f: Float) -> Int {
          let _: Int = math.abs(n)
          let _: Int = math.min(n, 0)
          let _: Int = math.max(n, 0)
          let _: Float = math.toFloat(n)
          let _: Int = math.toInt(f)
          let _: Option[Int] = math.divSafe(n, 2)
          let _: Int = math.wrappingAdd(n, 1)
          let _: Int = math.wrappingSub(n, 1)
          let _: Int = math.wrappingMul(n, 2)
          math.abs(n)
        }
        """);
  }

  @Test
  void recursiveRecordsRemainHashable() {
    ok(
        """
        import std.map
        record Node { value: Int, next: Option[Node] }
        fn f(m: Map[Node, Int]) -> Int { map.len(m) }
        """);
  }

  @Test
  void rejectsNonHashableMapKeysAndSetElements() {
    error("fn f(m: Map[Float, Str]) -> Int { 0 }", E210_NOT_HASHABLE, new Span(2, 13, 2, 18));
    error("fn f(s: Set[Float]) {}", E210_NOT_HASHABLE, new Span(2, 13, 2, 18));
    error(
        "record R { x: Float }\nfn f(m: Map[R, Int]) -> Int { 0 }",
        E210_NOT_HASHABLE,
        new Span(3, 13, 3, 14));
    error("fn f() { let _ = #{1.5: \"a\"} }", E210_NOT_HASHABLE, new Span(2, 20, 2, 23));
    error(
        "import std.set\nfn f() { let _ = set.of([1.5]) }",
        E210_NOT_HASHABLE,
        new Span(3, 25, 3, 30));
    error(
        "import std.map\nfn f() { let _ = map.put(#{}, 1.5, \"a\") }",
        E210_NOT_HASHABLE,
        new Span(3, 31, 3, 34));
    error(
        "import std.set\nfn f() { let _ = set.add(set.empty(), 1.5) }",
        E210_NOT_HASHABLE,
        new Span(3, 39, 3, 42));
  }

  @Test
  void emptyMapsAndSetsRequireContext() {
    error("fn f() { let _ = #{} }", E201_TYPE_ANNOTATION_NEEDED, new Span(2, 18, 2, 21));
    error(
        "import std.map\nfn f() { let _ = map.empty() }",
        E201_TYPE_ANNOTATION_NEEDED,
        new Span(3, 18, 3, 29));
    error(
        "import std.set\nfn f() { let _ = set.empty() }",
        E201_TYPE_ANNOTATION_NEEDED,
        new Span(3, 18, 3, 29));
    error(
        "import std.set\nfn f() { let _ = set.of([]) }",
        E201_TYPE_ANNOTATION_NEEDED,
        new Span(3, 25, 3, 27));
  }

  @Test
  void reportsMapSetTypeAndArityErrors() {
    error(
        "import std.map\nfn f(m: Map[Str, Int]) -> Option[Int] { map.get(m, 1) }",
        E202_TYPE_MISMATCH,
        new Span(3, 52, 3, 53));
    error(
        "import std.set\nfn f() { let _ = set.of(1) }", E202_TYPE_MISMATCH, new Span(3, 25, 3, 26));
    error(
        "import std.map\nfn f(m: Map[Str, Int]) { let _ = map.len(1) + map.len(m) }",
        E202_TYPE_MISMATCH,
        new Span(3, 42, 3, 43));
    error(
        "import std.set\nfn f() { let _ = set.len(1) }",
        E202_TYPE_MISMATCH,
        new Span(3, 26, 3, 27));
    error(
        "import std.map\nfn f(m: Map[Str, Int]) { let _ = map.put(m, 1) }",
        E203_WRONG_ARITY,
        new Span(3, 34, 3, 47));
    error(
        "import std.set\nfn f() { let _ = set.add(set.empty()) }",
        E203_WRONG_ARITY,
        new Span(3, 18, 3, 38));
  }

  private static void ok(String source) {
    assertEquals(List.of(), Tlang.check("demo.tl", "module demo\n" + source + "\n"));
  }

  private static Diagnostic error(String source, ErrorCode code, Span span) {
    var diagnostics = Tlang.check("demo.tl", "module demo\n" + source + "\n");
    assertEquals(1, diagnostics.size(), diagnostics.toString());
    var error = diagnostics.getFirst();
    assertEquals(code, error.code());
    assertEquals(span, error.span());
    assertEquals("demo.tl", error.file());
    assertEquals(Severity.ERROR, error.severity());
    return error;
  }

  @Test
  void runsConfigStyleMapLogic() throws Exception {
    String source =
        """
        module config
        import std.list
        import std.map
        import std.str
        pub fn parse(lines: List[Str]) -> Result[Map[Str, Str], Str] {
          var m: Map[Str, Str] = map.empty()
          for line in lines {
            let parts = str.split(line, "=")
            let count = str.parseInt("2")?
            let key = match list.get(parts, 0) {
              Some(k) if count > 0 && !str.isEmpty(k) -> str.trim(k)
              Some(_) -> { return Err("empty key") }
              None -> { return Err("missing key") }
            }
            let value = match list.get(parts, 1) {
              Some(v) -> str.trim(v)
              None -> { return Err("missing value for ${key}") }
            }
            m = map.put(m, key, value)
          }
          Ok(m)
        }
        pub fn lookup(m: Map[Str, Str], key: Str) -> Result[Str, Str] {
          match map.get(m, key) {
            Some(v) if !str.isEmpty(v) -> Ok(v)
            Some(_) -> Err("empty ${key}")
            None -> Err("missing ${key}")
          }
        }
        pub fn firstSetting(m: Map[Str, Str]) -> Option[Str] {
          let key = list.get(map.keys(m), 0)?
          map.get(m, key)
        }
        """;
    var diagnostics = Tlang.build("config.tl", source, output);
    assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    try (var loader = loader()) {
      var config = loader.loadClass("config");
      var parsed =
          config
              .getMethod("parse", TList.class)
              .invoke(null, new TList<>(List.of(" a = 1 ", "b=2")));
      assertEquals(new Result.Ok<>(new TMap<>(Map.of("a", "1", "b", "2"))), parsed);
      var map = new TMap<>(Map.of("a", "1"));
      var lookup = config.getMethod("lookup", TMap.class, String.class);
      assertEquals(new Result.Ok<>("1"), lookup.invoke(null, map, "a"));
      assertEquals(new Result.Err<>("missing z"), lookup.invoke(null, map, "z"));
      assertEquals(
          new Option.Some<>("1"), config.getMethod("firstSetting", TMap.class).invoke(null, map));
      var missing =
          config.getMethod("parse", TList.class).invoke(null, new TList<>(List.of("broken")));
      assertEquals(new Result.Err<>("missing value for broken"), missing);
      var emptyKey =
          config.getMethod("parse", TList.class).invoke(null, new TList<>(List.of("=1")));
      assertEquals(new Result.Err<>("empty key"), emptyKey);
    }
  }

  @Test
  void runsSetMapAndMathOperations() throws Exception {
    String source =
        """
        module tools
        import std.map
        import std.math
        import std.set
        pub fn literal() -> Map[Str, Int] { #{"a": 1, "b": 2} }
        pub fn emptyMap() -> Map[Str, Int] { #{} }
        pub fn fromEmpty() -> Map[Str, Int] {
          let m = map.put(#{}, "k", 5)
          map.put(m, "j", 6)
        }
        pub fn updated(m: Map[Str, Int]) -> Map[Str, Int] {
          map.put(map.remove(m, "a"), "c", 3)
        }
        pub fn unique(xs: List[Int]) -> List[Int] {
          let s = set.of(xs)
          let bigger = set.add(s, 99)
          let smaller = set.remove(bigger, 1)
          set.toList(smaller)
        }
        pub fn has(s: Set[Int], x: Int) -> Bool { set.contains(s, x) }
        pub fn size(xs: List[Int]) -> Int {
          let s = set.of(xs)
          set.len(set.add(s, 7))
        }
        pub fn emptySet() -> Set[Int] { set.empty() }
        pub fn safe(a: Int, b: Int) -> Option[Int] { math.divSafe(a, b) }
        pub fn average(a: Int, b: Int) -> Float {
          let count = math.toInt(math.toFloat(2))
          math.toFloat(math.wrappingAdd(a, b)) / math.toFloat(count)
        }
        pub fn clampedAbs(a: Int, b: Int) -> Int {
          math.max(math.min(math.abs(a), 10), b) + math.wrappingMul(2, 3)
        }
        pub fn wrap(n: Int) -> Int {
          math.wrappingAdd(math.wrappingSub(math.wrappingMul(n, 2), 1), 1)
        }
        """;
    var diagnostics = Tlang.build("tools.tl", source, output);
    assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    try (var loader = loader()) {
      var tools = loader.loadClass("tools");
      assertEquals(new TMap<>(Map.of("a", 1L, "b", 2L)), tools.getMethod("literal").invoke(null));
      assertEquals(new TMap<>(Map.of()), tools.getMethod("emptyMap").invoke(null));
      assertEquals(new TMap<>(Map.of("k", 5L, "j", 6L)), tools.getMethod("fromEmpty").invoke(null));
      assertEquals(
          new TMap<>(Map.of("b", 2L, "c", 3L)),
          tools
              .getMethod("updated", TMap.class)
              .invoke(null, new TMap<>(Map.of("a", 1L, "b", 2L))));
      assertEquals(
          new TList<>(List.of(2L, 3L, 99L)),
          tools
              .getMethod("unique", TList.class)
              .invoke(null, new TList<>(List.of(1L, 2L, 2L, 3L))));
      assertEquals(
          true,
          tools
              .getMethod("has", TSet.class, long.class)
              .invoke(null, new TSet<>(java.util.Set.of(2L)), 2L));
      assertEquals(
          3L, tools.getMethod("size", TList.class).invoke(null, new TList<>(List.of(1L, 1L, 2L))));
      assertEquals(new TSet<>(java.util.Set.of()), tools.getMethod("emptySet").invoke(null));
      assertEquals(
          new Option.Some<>(4L),
          tools.getMethod("safe", long.class, long.class).invoke(null, 8L, 2L));
      assertEquals(
          new Option.None<>(),
          tools.getMethod("safe", long.class, long.class).invoke(null, 8L, 0L));
      assertEquals(
          5.5,
          (double) tools.getMethod("average", long.class, long.class).invoke(null, 5L, 6L),
          0.0);
      assertEquals(
          16L, tools.getMethod("clampedAbs", long.class, long.class).invoke(null, -20L, 10L));
      assertEquals(-2L, tools.getMethod("wrap", long.class).invoke(null, Long.MAX_VALUE));
      assertEquals(10L, tools.getMethod("wrap", long.class).invoke(null, 5L));
    }
  }

  private URLClassLoader loader() throws IOException {
    return new URLClassLoader(
        new URL[] {output.toUri().toURL()}, Thread.currentThread().getContextClassLoader());
  }
}
