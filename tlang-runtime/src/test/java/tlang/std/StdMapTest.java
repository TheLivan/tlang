package tlang.std;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import tlang.runtime.Option;

class StdMapTest {
  @Test
  void emptyMapHasLengthZero() {
    var m = StdMap.<String, Long>empty();
    assertEquals(0L, StdMap.len(m));
    assertEquals(List.of(), StdMap.keys(m).values());
    assertEquals(List.of(), StdMap.values(m).values());
  }

  @Test
  void getPutContainsAndRemoveAreImmutable() {
    var base = StdMap.<String, Long>empty();
    var map = StdMap.put(StdMap.put(base, "b", 2L), "a", 1L);
    assertEquals(0L, StdMap.len(base));
    assertEquals(2L, StdMap.len(map));
    assertEquals(new Option.Some<>(1L), StdMap.get(map, "a"));
    assertInstanceOf(Option.None.class, StdMap.get(map, "missing"));
    assertTrue(StdMap.containsKey(map, "b"));
    assertFalse(StdMap.containsKey(map, "missing"));
    assertEquals(List.of("b", "a"), StdMap.keys(map).values());
    assertEquals(List.of(2L, 1L), StdMap.values(map).values());

    var replaced = StdMap.put(map, "b", 20L);
    assertEquals(new Option.Some<>(20L), StdMap.get(replaced, "b"));
    assertEquals(new Option.Some<>(2L), StdMap.get(map, "b"));
    assertEquals(List.of("b", "a"), StdMap.keys(replaced).values());

    var removed = StdMap.remove(map, "b");
    assertFalse(StdMap.containsKey(removed, "b"));
    assertEquals(List.of("a"), StdMap.keys(removed).values());
    assertEquals(List.of("b", "a"), StdMap.keys(map).values());

    assertThrows(NullPointerException.class, () -> StdMap.get(map, null));
    assertThrows(NullPointerException.class, () -> StdMap.put(map, null, 1L));
    assertThrows(NullPointerException.class, () -> StdMap.put(map, "c", null));
    assertThrows(NullPointerException.class, () -> StdMap.remove(map, null));
    assertThrows(NullPointerException.class, () -> StdMap.containsKey(map, null));
  }
}
