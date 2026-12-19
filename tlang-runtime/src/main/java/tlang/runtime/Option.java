package tlang.runtime;

import java.util.Objects;

public sealed interface Option<T> {

  record Some<T>(T value) implements Option<T> {
    public Some {
      Objects.requireNonNull(value, "value");
    }
  }

  record None<T>() implements Option<T> {}
}
