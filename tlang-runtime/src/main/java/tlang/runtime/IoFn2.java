package tlang.runtime;

/** Effectful 2-argument function. */
@FunctionalInterface
public interface IoFn2<A, B, R> {
  R apply(A a, B b);
}
