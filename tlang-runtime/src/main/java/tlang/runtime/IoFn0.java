package tlang.runtime;

/** Effectful 0-argument function. */
@FunctionalInterface
public interface IoFn0<R> {
  R apply();
}
