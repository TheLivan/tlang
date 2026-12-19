package tlang.runtime;

/** Text representation used by string interpolation. */
public final class TRuntime {
  private TRuntime() {}

  public static String show(Object value) {
    return value.toString();
  }
}
