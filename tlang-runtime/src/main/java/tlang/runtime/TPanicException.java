package tlang.runtime;

import java.util.Objects;

public final class TPanicException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  private final String kind;
  private final String file;
  private final int line;
  private final String expression;
  private final String left;
  private final String right;
  private final transient PowerAssert.Diff diff;

  public TPanicException(String message) {
    this(message, "PANIC", "", 0, "", "", "", null);
  }

  public TPanicException(
      String message,
      String kind,
      String file,
      int line,
      String expression,
      String left,
      String right,
      PowerAssert.Diff diff) {
    super(Objects.requireNonNull(message));
    this.kind = kind;
    this.file = file;
    this.line = line;
    this.expression = expression;
    this.left = left;
    this.right = right;
    this.diff = diff;
  }

  public String kind() {
    return kind;
  }

  public String file() {
    return file;
  }

  public int line() {
    return line;
  }

  public String expression() {
    return expression;
  }

  public String left() {
    return left;
  }

  public String right() {
    return right;
  }

  public PowerAssert.Diff diff() {
    return diff;
  }
}
