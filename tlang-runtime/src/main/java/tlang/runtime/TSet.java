package tlang.runtime;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public record TSet<T>(Set<T> values) {
  public TSet {
    Objects.requireNonNull(values, "values");
    var copy = new LinkedHashSet<T>();
    for (T value : values) {
      copy.add(Objects.requireNonNull(value, "value"));
    }
    values = Collections.unmodifiableSet(copy);
  }

  @Override
  public String toString() {
    return values.stream().map(TRuntime::show).collect(Collectors.joining(", ", "Set[", "]"));
  }
}
