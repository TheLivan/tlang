package tlang.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ValueTypesTest {
  @Test
  void listTakesAnImmutableSnapshot() {
    var original = new ArrayList<>(List.of(1L));
    var list = new TList<>(original);
    original.clear();
    assertEquals(List.of(1L), list.values());
    assertThrows(UnsupportedOperationException.class, () -> list.values().clear());
  }

  @Test
  void showsNestedValues() {
    var nestedOk = new Option.Some<>(new Result.Ok<>(3L));
    var nestedErr = new Result.Err<>(new Option.None<>());
    var list = new TList<>(List.of(nestedOk, nestedErr));
    assertEquals("Unit", Unit.INSTANCE.toString());
    assertEquals("Unit", TRuntime.show(Unit.INSTANCE));
    assertEquals("Some(Ok(3))", nestedOk.toString());
    assertEquals("Some(Ok(3))", TRuntime.show(nestedOk));
    assertEquals("Err(None)", nestedErr.toString());
    assertEquals("Err(None)", TRuntime.show(nestedErr));
    assertEquals("[Some(Ok(3)), Err(None)]", list.toString());
    assertEquals("[Some(Ok(3)), Err(None)]", TRuntime.show(list));
  }

  @Test
  void rejectsNullsAtBoundary() {
    assertThrows(NullPointerException.class, () -> new Option.Some<String>(null));
    assertThrows(NullPointerException.class, () -> new Result.Ok<String, String>(null));
    assertThrows(NullPointerException.class, () -> new Result.Err<String, String>(null));
  }

  @Test
  void mapTakesAnImmutableOrderedSnapshotAndRejectsNulls() {
    var original = new LinkedHashMap<String, Long>();
    original.put("b", 2L);
    original.put("a", 1L);
    var map = new TMap<>(original);
    original.clear();
    assertEquals(List.of("b", "a"), List.copyOf(map.entries().keySet()));
    assertEquals(new TMap<>(Map.of("a", 1L, "b", 2L)), map);
    assertThrows(UnsupportedOperationException.class, () -> map.entries().put("c", 3L));
    assertThrows(NullPointerException.class, () -> new TMap<String, Long>(null));

    var withNullKey = new HashMap<Object, Long>();
    withNullKey.put(null, 1L);
    assertThrows(NullPointerException.class, () -> new TMap<>(withNullKey));
    var withNullValue = new HashMap<Object, Long>();
    withNullValue.put("a", null);
    assertThrows(NullPointerException.class, () -> new TMap<>(withNullValue));
  }

  @Test
  void showsMaps() {
    var ordered = new LinkedHashMap<String, Object>();
    ordered.put("b", new Option.Some<>(1L));
    ordered.put("a", 2L);
    var map = new TMap<>(ordered);
    assertEquals("#{b: Some(1), a: 2}", map.toString());
    assertEquals("#{b: Some(1), a: 2}", TRuntime.show(map));
    assertEquals("#{}", new TMap<String, Long>(Map.of()).toString());
  }

  @Test
  void setTakesAnImmutableSnapshotAndRejectsNulls() {
    var original = new LinkedHashSet<>(List.of("b", "a", "b"));
    var set = new TSet<>(original);
    original.clear();
    assertEquals(List.of("b", "a"), List.copyOf(set.values()));
    assertEquals(new TSet<>(Set.of("a", "b")), set);
    assertThrows(UnsupportedOperationException.class, () -> set.values().add("c"));
    assertThrows(NullPointerException.class, () -> new TSet<String>(null));
    var withNull = new LinkedHashSet<String>();
    withNull.add(null);
    assertThrows(NullPointerException.class, () -> new TSet<>(withNull));
  }

  @Test
  void showsSets() {
    var set = new TSet<Object>(new LinkedHashSet<Object>(List.of("b", new Option.Some<>(1L))));
    assertEquals("Set[b, Some(1)]", set.toString());
    assertEquals("Set[b, Some(1)]", TRuntime.show(set));
    assertEquals("Set[]", new TSet<Object>(Set.of()).toString());
  }

  @Test
  void matchesOptionByPattern() {
    Option<Integer> some = new Option.Some<>(42);
    Option<Integer> none = new Option.None<>();

    int present =
        switch (some) {
          case Option.Some<Integer>(Integer value) -> value;
          case Option.None<Integer>() -> -1;
        };
    int empty =
        switch (none) {
          case Option.Some<Integer>(Integer value) -> value;
          case Option.None<Integer>() -> -1;
        };
    assertEquals(42, present);
    assertEquals(-1, empty);
  }

  @Test
  void matchesResultByPattern() {
    Result<Integer, String> ok = new Result.Ok<>(7);
    Result<Integer, String> err = new Result.Err<>("failed");

    assertEquals(
        "ok:7",
        switch (ok) {
          case Result.Ok<Integer, String>(Integer value) -> "ok:" + value;
          case Result.Err<Integer, String>(String error) -> "err:" + error;
        });
    assertEquals(
        "err:failed",
        switch (err) {
          case Result.Ok<Integer, String>(Integer value) -> "ok:" + value;
          case Result.Err<Integer, String>(String error) -> "err:" + error;
        });
  }
}
