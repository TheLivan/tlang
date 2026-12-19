package tlang.runtime;

import java.util.Objects;

public sealed interface Option<T> {

  record Some<T>(T value) implements Option<T> {
    public Some {
      Objects.requireNonNull(value, "value");
    }

    @Override
    public String toString() {
      return "Some(" + TRuntime.show(value) + ")";
    }
  }

  record None<T>() implements Option<T> {
    @Override
    public String toString() {
      return "None";
    }
  }
}
