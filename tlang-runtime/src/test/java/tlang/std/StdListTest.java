package tlang.std;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tlang.runtime.Option;
import tlang.runtime.TList;

class StdListTest {
  @Test
  void checksEmptyAndLength() {
    var empty = new TList<>(List.of());
    var xs = new TList<>(List.of("a", "b"));
    assertTrue(StdList.isEmpty(empty));
    assertFalse(StdList.isEmpty(xs));
    assertEquals(0L, StdList.len(empty));
    assertEquals(2L, StdList.len(xs));
  }

  @Test
  void getsByIndexAndReturnsNoneOutOfBounds() {
    var xs = new TList<>(List.of(10L, 20L));
    assertEquals(new Option.Some<>(10L), StdList.get(xs, 0));
    assertEquals(new Option.Some<>(20L), StdList.get(xs, 1));
    for (long index : new long[] {-1, 2, Long.MIN_VALUE, Long.MAX_VALUE}) {
      assertInstanceOf(Option.None.class, StdList.get(xs, index));
    }
    assertInstanceOf(Option.None.class, StdList.get(new TList<Integer>(List.of()), 0));
  }

  @Test
  void pushAndConcatReturnNewLists() {
    var original = new ArrayList<>(List.of(1L));
    var xs = new TList<>(original);
    var pushed = StdList.push(xs, 2L);
    assertEquals(List.of(1L), xs.values());
    assertEquals(List.of(1L, 2L), pushed.values());
    original.add(99L);
    assertEquals(List.of(1L, 2L), pushed.values());

    var a = new TList<>(List.of(1L, 2L));
    var b = new TList<>(List.of(3L));
    assertEquals(List.of(1L, 2L, 3L), StdList.concat(a, b).values());
    assertEquals(List.of(1L, 2L), a.values());
    assertEquals(List.of(3L), b.values());
    assertEquals(List.of(3L), StdList.concat(new TList<Long>(List.of()), b).values());
    assertEquals(List.of(1L, 2L), StdList.concat(a, new TList<Long>(List.of())).values());
  }

  @Test
  void sumsWithCheckedOverflow() {
    assertEquals(0L, StdList.sum(new TList<>(List.of())));
    assertEquals(3L, StdList.sum(new TList<>(List.of(4L, -1L))));
    assertEquals(Long.MAX_VALUE, StdList.sum(new TList<>(List.of(Long.MAX_VALUE, 0L))));
    assertEquals(Long.MIN_VALUE, StdList.sum(new TList<>(List.of(Long.MIN_VALUE, 0L))));
    assertThrows(
        ArithmeticException.class, () -> StdList.sum(new TList<>(List.of(Long.MAX_VALUE, 1L))));
    assertThrows(
        ArithmeticException.class, () -> StdList.sum(new TList<>(List.of(Long.MIN_VALUE, -1L))));
  }

  @Test
  void rangesAreAscendingHalfOpenAndEmptyWhenReversed() {
    assertEquals(List.of(), StdList.range(5L, 5L).values());
    assertEquals(List.of(), StdList.range(3L, -2L).values());
    assertEquals(List.of(4L), StdList.range(4L, 5L).values());
    assertEquals(List.of(0L, 1L, 2L, 3L), StdList.range(0L, 4L).values());
    assertEquals(List.of(-2L, -1L, 0L), StdList.range(-2L, 1L).values());
    assertEquals(
        List.of(Long.MAX_VALUE - 2, Long.MAX_VALUE - 1),
        StdList.range(Long.MAX_VALUE - 2, Long.MAX_VALUE).values());
    assertEquals(
        List.of(Long.MIN_VALUE, Long.MIN_VALUE + 1),
        StdList.range(Long.MIN_VALUE, Long.MIN_VALUE + 2).values());
  }

  @Test
  void rejectsRangesExceedingListCapacityOrOverflowing() {
    assertThrows(IllegalArgumentException.class, () -> StdList.range(0L, 2_147_483_648L));
    assertThrows(
        IllegalArgumentException.class, () -> StdList.range(Long.MIN_VALUE, Long.MAX_VALUE));
    assertThrows(IllegalArgumentException.class, () -> StdList.range(Long.MIN_VALUE, 1L));
  }

  @Test
  void mapsFiltersAndFoldsLists() {
    var xs = new TList<>(List.of(1L, 2L, 3L, 4L));
    assertEquals(List.of("2", "4", "6", "8"), StdList.map(xs, x -> Long.toString(x * 2)).values());
    assertEquals(List.of(2L, 4L), StdList.filter(xs, x -> x % 2 == 0).values());
    assertEquals(10L, StdList.fold(xs, 0L, Long::sum));
    assertEquals(List.of(), StdList.map(new TList<Long>(List.of()), x -> x + 1).values());
    assertEquals(42L, StdList.fold(new TList<Long>(List.of()), 42L, Long::sum));
  }
}
