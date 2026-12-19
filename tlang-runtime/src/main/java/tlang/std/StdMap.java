package tlang.std;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tlang.runtime.Option;
import tlang.runtime.TList;
import tlang.runtime.TMap;

/** Pure functions in std.map. */
public final class StdMap {
  private StdMap() {}

  public static <K, V> TMap<K, V> empty() {
    return new TMap<>(Map.of());
  }

  public static <K, V> long len(TMap<K, V> m) {
    return m.entries().size();
  }

  public static <K, V> Option<V> get(TMap<K, V> m, K key) {
    Objects.requireNonNull(key, "key");
    var value = m.entries().get(key);
    if (value == null) {
      return new Option.None<>();
    }
    return new Option.Some<>(value);
  }

  public static <K, V> TMap<K, V> put(TMap<K, V> m, K key, V value) {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(value, "value");
    var entries = new LinkedHashMap<K, V>(m.entries());
    entries.put(key, value);
    return new TMap<>(entries);
  }

  public static <K, V> TMap<K, V> remove(TMap<K, V> m, K key) {
    Objects.requireNonNull(key, "key");
    var entries = new LinkedHashMap<K, V>(m.entries());
    entries.remove(key);
    return new TMap<>(entries);
  }

  public static <K, V> boolean containsKey(TMap<K, V> m, K key) {
    Objects.requireNonNull(key, "key");
    return m.entries().containsKey(key);
  }

  public static <K, V> TList<K> keys(TMap<K, V> m) {
    return new TList<>(List.copyOf(m.entries().keySet()));
  }

  public static <K, V> TList<V> values(TMap<K, V> m) {
    return new TList<>(List.copyOf(m.entries().values()));
  }
}
