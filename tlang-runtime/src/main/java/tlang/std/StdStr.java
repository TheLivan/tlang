package tlang.std;

import java.util.List;
import java.util.regex.Pattern;
import tlang.runtime.Result;
import tlang.runtime.TList;

/** Pure functions in std.str. */
public final class StdStr {
  private static final Pattern DECIMAL =
      Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");

  private StdStr() {}

  public static long len(String s) {
    return s.codePointCount(0, s.length());
  }

  public static boolean isEmpty(String s) {
    return s.isEmpty();
  }

  public static String trim(String s) {
    return s.strip();
  }

  public static TList<String> split(String s, String sep) {
    if (sep.isEmpty()) {
      return new TList<>(s.codePoints().mapToObj(Character::toString).toList());
    }
    return new TList<>(List.of(s.split(Pattern.quote(sep), -1)));
  }

  public static String join(TList<String> xs, String sep) {
    return String.join(sep, xs.values());
  }

  public static boolean startsWith(String s, String prefix) {
    return s.startsWith(prefix);
  }

  public static boolean endsWith(String s, String suffix) {
    return s.endsWith(suffix);
  }

  public static boolean contains(String s, String sub) {
    return s.contains(sub);
  }

  public static Result<Long, String> parseInt(String s) {
    try {
      return new Result.Ok<>(Long.parseLong(s));
    } catch (NumberFormatException e) {
      return new Result.Err<>("Invalid Int");
    }
  }

  public static Result<Double, String> parseFloat(String s) {
    if (DECIMAL.matcher(s).matches()) {
      double value = Double.parseDouble(s);
      if (Double.isFinite(value)) {
        return new Result.Ok<>(value);
      }
    }
    return new Result.Err<>("Invalid Float");
  }

  public static String fromInt(long n) {
    return Long.toString(n);
  }

  public static String fromFloat(double x) {
    return Double.toString(x);
  }
}
