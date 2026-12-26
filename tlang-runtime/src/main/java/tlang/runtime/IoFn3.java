package tlang.runtime;

/** Effectful 3-argument function. */
@FunctionalInterface
public interface IoFn3<A, B, C, R> {
  R apply(A a, B b, C c);
}
