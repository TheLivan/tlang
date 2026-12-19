package tlang.std;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import tlang.runtime.TList;

class StdSetTest {
  @Test
  void buildsAndTransformsSetsImmutably() {
    var empty = StdSet.<String>empty();
    assertEquals(0L, StdSet.len(empty));
    var fromList = StdSet.of(new TList<>(List.of("b", "a", "b")));
    assertEquals(2L, StdSet.len(fromList));
    assertEquals(List.of("b", "a"), StdSet.toList(fromList).values());
    assertTrue(StdSet.contains(fromList, "a"));
    assertFalse(StdSet.contains(fromList, "c"));

    var added = StdSet.add(fromList, "c");
    assertTrue(StdSet.contains(added, "c"));
    assertFalse(StdSet.contains(fromList, "c"));
    assertEquals(List.of("b", "a", "c"), StdSet.toList(added).values());

    var removed = StdSet.remove(added, "a");
    assertFalse(StdSet.contains(removed, "a"));
    assertEquals(List.of("b", "c"), StdSet.toList(removed).values());
    assertEquals(3L, StdSet.len(added));

    assertThrows(NullPointerException.class, () -> StdSet.add(fromList, null));
    assertThrows(NullPointerException.class, () -> StdSet.remove(fromList, null));
    assertThrows(NullPointerException.class, () -> StdSet.contains(fromList, null));
  }
}
