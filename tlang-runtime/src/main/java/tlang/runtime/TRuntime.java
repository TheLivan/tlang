package tlang.runtime;

/** Text representation used by string interpolation. */
public final class TRuntime {
  private TRuntime() {}

  public static String show(Object value) {
    return switch (value) {
      case Unit ignored -> "Unit";
      case Option.None<?> ignored -> "None";
      case Option.Some<?> some -> "Some(" + show(some.value()) + ")";
      case Result.Ok<?, ?> ok -> "Ok(" + show(ok.value()) + ")";
      case Result.Err<?, ?> err -> "Err(" + show(err.error()) + ")";
      // Generated records and enum variants already have structural toString methods.
      default -> value.toString();
    };
  }
}
