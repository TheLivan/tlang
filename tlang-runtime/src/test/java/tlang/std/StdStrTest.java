package tlang.std;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tlang.runtime.Result;
import tlang.runtime.TList;

class StdStrTest {
  @Test
  void splitsOnLiteralSeparatorsWithoutLosingEmptyFields() {
    var parts = StdStr.split(".a..", ".");
    assertEquals(List.of("", "a", "", ""), parts.values());
    assertEquals(".a..", StdStr.join(parts, "."));
    assertEquals(List.of(""), StdStr.split("", ",").values());
    assertEquals("", StdStr.join(new TList<>(List.of()), ","));
  }

  @Test
  void countsAndSplitsByUnicodeCodePoint() {
    assertEquals(2, StdStr.len("🌍x"));
    assertEquals(List.of("🌍", "x"), StdStr.split("🌍x", "").values());
    assertEquals(List.of(), StdStr.split("", "").values());
    assertEquals("x", StdStr.trim("\u2003x\n"));
  }

  @Test
  void roundTripsNumbers() {
    for (long n : new long[] {Long.MIN_VALUE, 0, Long.MAX_VALUE}) {
      assertEquals(new Result.Ok<>(n), StdStr.parseInt(StdStr.fromInt(n)));
    }
    for (double n : new double[] {-0.0, -0.5, Double.MIN_VALUE, Double.MAX_VALUE}) {
      assertEquals(new Result.Ok<>(n), StdStr.parseFloat(StdStr.fromFloat(n)));
    }
    assertEquals(new Result.Ok<>(42L), StdStr.parseInt("+42"));
    assertEquals(new Result.Ok<>(-25.0), StdStr.parseFloat("-2.5e1"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " 1", "3.1", "7_000", "9223372036854775808", "-9223372036854775809"})
  void badIntegersReturnErr(String input) {
    assertInstanceOf(Result.Err.class, StdStr.parseInt(input));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "1.0 ", "NaN", "Infinity", "0x1p0", "1.0f", "1e999"})
  void badFloatsReturnErr(String input) {
    assertInstanceOf(Result.Err.class, StdStr.parseFloat(input));
  }
}
