package tlang.runtime;

import java.lang.reflect.RecordComponent;

/** Text representation used by string interpolation. */
public final class TRuntime {
  private TRuntime() {}

  public static String show(Object value) {
    if (value == null) {
      return "null";
    }
    if (value instanceof Record && !isBuiltinRecord(value)) {
      Class<?> type = value.getClass();
      RecordComponent[] components = type.getRecordComponents();
      if (components.length == 0) {
        return type.getSimpleName();
      }
      var body = new StringBuilder();
      for (RecordComponent component : components) {
        if (!body.isEmpty()) {
          body.append(", ");
        }
        body.append(component.getName())
            .append(": ")
            .append(showField(componentValue(component, value)));
      }
      return type.getSimpleName() + " { " + body + " }";
    }
    return value.toString();
  }

  @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // private user records live in other pkgs
  static Object componentValue(RecordComponent component, Object target) {
    try {
      var accessor = component.getAccessor();
      accessor.setAccessible(true);
      return accessor.invoke(target);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(e);
    }
  }

  private static boolean isBuiltinRecord(Object value) {
    return value instanceof Option<?>
        || value instanceof Result<?, ?>
        || value instanceof TList<?>
        || value instanceof TMap<?, ?>
        || value instanceof TSet<?>;
  }

  private static String showField(Object value) {
    if (value == null) {
      return "null";
    }
    if (value instanceof String text) {
      return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
    return show(value);
  }
}
