package tlang.runtime;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

public record TMap<K, V>(Map<K, V> entries) {
  public TMap {
    Objects.requireNonNull(entries, "entries");
    var copy = new LinkedHashMap<K, V>();
    for (var entry : entries.entrySet()) {
      copy.put(
          Objects.requireNonNull(entry.getKey(), "key"),
          Objects.requireNonNull(entry.getValue(), "value"));
    }
    entries = Collections.unmodifiableMap(copy);
  }

  @Override
  public String toString() {
    return entries.entrySet().stream()
        .map(entry -> TRuntime.show(entry.getKey()) + ": " + TRuntime.show(entry.getValue()))
        .collect(Collectors.joining(", ", "#{", "}"));
  }
}
