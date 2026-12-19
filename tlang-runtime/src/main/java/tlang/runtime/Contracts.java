package tlang.runtime;

public final class Contracts {
  private Contracts() {}

  public static void require(boolean condition, String file, int line, String expression) {
    if (!condition) {
      throw new TPanicException(
          "Precondition failed: " + expression,
          "CONTRACT_VIOLATION",
          file,
          line,
          expression,
          "",
          "",
          null);
    }
  }

  public static void ensure(boolean condition, String file, int line, String expression) {
    if (!condition) {
      throw new TPanicException(
          "Postcondition failed: " + expression,
          "CONTRACT_VIOLATION",
          file,
          line,
          expression,
          "",
          "",
          null);
    }
  }
}
