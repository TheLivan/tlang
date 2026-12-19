package tlang.runtime;

import java.lang.reflect.RecordComponent;
import java.util.Objects;

public final class PowerAssert {
  private PowerAssert() {}

  public record Diff(String path, Object actual, Object expected) {}

  public static void assertTrue(
      boolean condition, String file, int line, String expression, String message) {
    if (!condition) {
      String text =
          message == null || message.isBlank() ? "Assertion failed: " + expression : message;
      throw new TPanicException(
          text, "ASSERTION_FAILED", file, line, expression, "false", "true", null);
    }
  }

  public static void assertComparison(
      boolean passed,
      Object left,
      Object right,
      String op,
      String file,
      int line,
      String expression,
      String message) {
    if (!passed) {
      Diff diff = "==".equals(op) ? diff(left, right) : null;
      String text =
          message == null || message.isBlank() ? "Assertion failed: " + expression : message;
      throw new TPanicException(
          text,
          "ASSERTION_FAILED",
          file,
          line,
          expression,
          TRuntime.show(left),
          TRuntime.show(right),
          diff);
    }
  }

  public static Diff diff(Object actual, Object expected) {
    return diff(actual, expected, "");
  }

  private static Diff diff(Object actual, Object expected, String path) {
    if (Objects.equals(actual, expected)) {
      return null;
    }
    if (actual instanceof Option.Some<?> a && expected instanceof Option.Some<?> e) {
      return diff(a.value(), e.value(), join(path, "Some.value"));
    }
    if (actual instanceof Result.Ok<?, ?> a && expected instanceof Result.Ok<?, ?> e) {
      return diff(a.value(), e.value(), join(path, "Ok.value"));
    }
    if (actual instanceof Result.Err<?, ?> a && expected instanceof Result.Err<?, ?> e) {
      return diff(a.error(), e.error(), join(path, "Err.error"));
    }
    if (actual instanceof TList<?> a && expected instanceof TList<?> e) {
      var av = a.values();
      var ev = e.values();
      int common = Math.min(av.size(), ev.size());
      for (int i = 0; i < common; i++) {
        if (!Objects.equals(av.get(i), ev.get(i))) {
          return diff(av.get(i), ev.get(i), join(path, "[" + i + "]"));
        }
      }
      if (av.size() != ev.size()) {
        return new Diff(join(path, "len"), av.size(), ev.size());
      }
      return null;
    }
    if (actual instanceof TMap<?, ?> a && expected instanceof TMap<?, ?> e) {
      var ae = a.entries();
      var ee = e.entries();
      for (var entry : ae.entrySet()) {
        Object key = entry.getKey();
        String segment = "[" + TRuntime.show(key) + "]";
        if (!ee.containsKey(key)) {
          return new Diff(join(path, segment), entry.getValue(), null);
        }
        if (!Objects.equals(entry.getValue(), ee.get(key))) {
          return diff(entry.getValue(), ee.get(key), join(path, segment));
        }
      }
      for (var entry : ee.entrySet()) {
        if (!ae.containsKey(entry.getKey())) {
          return new Diff(
              join(path, "[" + TRuntime.show(entry.getKey()) + "]"), null, entry.getValue());
        }
      }
      return null;
    }
    if (actual != null
        && expected != null
        && actual.getClass() == expected.getClass()
        && actual.getClass().isRecord()
        && !(actual instanceof TSet<?>)) {
      for (RecordComponent component : actual.getClass().getRecordComponents()) {
        Object av = TRuntime.componentValue(component, actual);
        Object ev = TRuntime.componentValue(component, expected);
        if (!Objects.equals(av, ev)) {
          return diff(av, ev, join(path, component.getName()));
        }
      }
      return null;
    }
    return new Diff(path, actual, expected);
  }

  private static String join(String prefix, String segment) {
    if (prefix.isEmpty()) {
      return segment;
    }
    return segment.startsWith("[") ? prefix + segment : prefix + "." + segment;
  }
}
