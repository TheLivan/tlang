package tlang.runtime;

/** Effectful 4-argument function. */
@FunctionalInterface
public interface IoFn4<A, B, C, D, R> {
  R apply(A a, B b, C c, D d);
}
