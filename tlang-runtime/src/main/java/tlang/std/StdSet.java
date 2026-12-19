package tlang.std;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import tlang.runtime.TList;
import tlang.runtime.TSet;

/** Pure functions in std.set. */
public final class StdSet {
  private StdSet() {}

  public static <T> TSet<T> empty() {
    return new TSet<>(Set.of());
  }

  public static <T> TSet<T> of(TList<T> xs) {
    return new TSet<>(new LinkedHashSet<T>(xs.values()));
  }

  public static <T> TSet<T> add(TSet<T> s, T value) {
    Objects.requireNonNull(value, "value");
    var values = new LinkedHashSet<T>(s.values());
    values.add(value);
    return new TSet<>(values);
  }

  public static <T> TSet<T> remove(TSet<T> s, T value) {
    Objects.requireNonNull(value, "value");
    var values = new LinkedHashSet<T>(s.values());
    values.remove(value);
    return new TSet<>(values);
  }

  public static <T> boolean contains(TSet<T> s, T value) {
    Objects.requireNonNull(value, "value");
    return s.values().contains(value);
  }

  public static <T> long len(TSet<T> s) {
    return s.values().size();
  }

  public static <T> TList<T> toList(TSet<T> s) {
    return new TList<>(List.copyOf(s.values()));
  }
}
