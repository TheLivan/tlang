package tlang.runtime;

import java.util.Objects;

public sealed interface Result<T, E> {

  record Ok<T, E>(T value) implements Result<T, E> {
    public Ok {
      Objects.requireNonNull(value, "value");
    }

    @Override
    public String toString() {
      return "Ok(" + TRuntime.show(value) + ")";
    }
  }

  record Err<T, E>(E error) implements Result<T, E> {
    public Err {
      Objects.requireNonNull(error, "error");
    }

    @Override
    public String toString() {
      return "Err(" + TRuntime.show(error) + ")";
    }
  }
}
