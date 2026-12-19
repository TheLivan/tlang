package tlang.runtime;

import java.util.Objects;

public final class TPanicException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public TPanicException(String message) {
    super(Objects.requireNonNull(message));
  }
}
