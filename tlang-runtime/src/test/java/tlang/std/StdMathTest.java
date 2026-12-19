package tlang.std;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import tlang.runtime.Option;

class StdMathTest {
  @Test
  void computesAbsMinMaxAndConversions() {
    assertEquals(5L, StdMath.abs(-5L));
    assertEquals(0L, StdMath.abs(0L));
    assertEquals(Long.MAX_VALUE, StdMath.abs(Long.MAX_VALUE));
    assertEquals(-3L, StdMath.min(-3L, 4L));
    assertEquals(4L, StdMath.max(-3L, 4L));
    assertEquals(42.0, StdMath.toFloat(42L));
    assertEquals(42L, StdMath.toInt(42.9));
    assertEquals(-42L, StdMath.toInt(-42.9));
  }

  @Test
  void absOverflowPanics() {
    assertThrows(ArithmeticException.class, () -> StdMath.abs(Long.MIN_VALUE));
  }

  @Test
  void divSafeReturnsNoneForZeroAndPanicsOnOverflow() {
    assertEquals(new Option.Some<>(3L), StdMath.divSafe(7L, 2L));
    assertEquals(new Option.Some<>(-3L), StdMath.divSafe(-7L, 2L));
    assertInstanceOf(Option.None.class, StdMath.divSafe(1L, 0L));
    assertInstanceOf(Option.None.class, StdMath.divSafe(0L, 0L));
    assertThrows(ArithmeticException.class, () -> StdMath.divSafe(Long.MIN_VALUE, -1L));
  }

  @Test
  void wrappingOperationsIgnoreOverflow() {
    assertEquals(Long.MIN_VALUE, StdMath.wrappingAdd(Long.MAX_VALUE, 1L));
    assertEquals(Long.MAX_VALUE, StdMath.wrappingSub(Long.MIN_VALUE, 1L));
    assertEquals(1L, StdMath.wrappingMul(Long.MAX_VALUE, Long.MAX_VALUE));
  }
}
