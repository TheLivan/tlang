package tlang.runtime;

/** Effectful 1-argument function. */
@FunctionalInterface
public interface IoFn1<A, R> {
  R apply(A a);
}
