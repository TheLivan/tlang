package tlang.std;

import tlang.runtime.Option;

/** Pure functions in std.math. */
public final class StdMath {
  private StdMath() {}

  public static long abs(long n) {
    return Math.absExact(n);
  }

  public static long min(long a, long b) {
    return Math.min(a, b);
  }

  public static long max(long a, long b) {
    return Math.max(a, b);
  }

  public static double toFloat(long n) {
    return (double) n;
  }

  public static long toInt(double x) {
    return (long) x;
  }

  public static Option<Long> divSafe(long a, long b) {
    if (b == 0) {
      return new Option.None<>();
    }
    return new Option.Some<>(Math.divideExact(a, b));
  }

  public static long wrappingAdd(long a, long b) {
    return a + b;
  }

  public static long wrappingSub(long a, long b) {
    return a - b;
  }

  public static long wrappingMul(long a, long b) {
    return a * b;
  }
}
