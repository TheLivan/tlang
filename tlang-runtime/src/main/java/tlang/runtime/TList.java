package tlang.runtime;

import java.util.List;
import java.util.stream.Collectors;

public record TList<T>(List<T> values) {
  public TList {
    values = List.copyOf(values);
  }

  @Override
  public String toString() {
    return values.stream().map(TRuntime::show).collect(Collectors.joining(", ", "[", "]"));
  }
}
