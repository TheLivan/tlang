package tlang.std;

import java.util.ArrayList;
import java.util.List;
import tlang.runtime.Option;
import tlang.runtime.TList;

/** Pure functions in std.list. */
public final class StdList {
  private StdList() {}

  public static <T> boolean isEmpty(TList<T> xs) {
    return xs.values().isEmpty();
  }

  public static <T> long len(TList<T> xs) {
    return xs.values().size();
  }

  public static <T> Option<T> get(TList<T> xs, long index) {
    if (index < 0 || index >= xs.values().size()) {
      return new Option.None<>();
    }
    return new Option.Some<>(xs.values().get((int) index));
  }

  public static <T> TList<T> push(TList<T> xs, T value) {
    var result = new ArrayList<T>(Math.incrementExact(xs.values().size()));
    result.addAll(xs.values());
    result.add(value);
    return new TList<>(result);
  }

  public static <T> TList<T> concat(TList<T> a, TList<T> b) {
    var result = new ArrayList<T>(Math.addExact(a.values().size(), b.values().size()));
    result.addAll(a.values());
    result.addAll(b.values());
    return new TList<>(result);
  }

  public static long sum(TList<Long> xs) {
    long total = 0;
    for (long value : xs.values()) {
      total = Math.addExact(total, value);
    }
    return total;
  }

  public static TList<Long> range(long start, long endExclusive) {
    if (start >= endExclusive) {
      return new TList<>(List.of());
    }
    int count;
    try {
      count = Math.toIntExact(Math.subtractExact(endExclusive, start));
    } catch (ArithmeticException e) {
      throw new IllegalArgumentException("range exceeds List capacity", e);
    }
    var result = new ArrayList<Long>(count);
    for (long value = start; value < endExclusive; value++) {
      result.add(value);
    }
    return new TList<>(result);
  }
}
