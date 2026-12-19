package com.thelivan.tlang;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class StdlibTest {
  @Test
  void everyRuntimeTargetMatchesPublicStaticMethodArity() throws ClassNotFoundException {
    for (Stdlib.Function fn : Stdlib.all()) {
      if (!fn.javaTarget().startsWith("tlang.std.")) {
        continue;
      }
      int dot = fn.javaTarget().lastIndexOf('.');
      Class<?> owner = Class.forName(fn.javaTarget().substring(0, dot));
      String methodName = fn.javaTarget().substring(dot + 1);
      int arity =
          switch (fn.signature()) {
            case Stdlib.Signature.Fixed(var params, var ignored) -> params.size();
            case Stdlib.Signature.ListGeneric list ->
                switch (list) {
                  case IS_EMPTY, LEN -> 1;
                  case GET, PUSH, CONCAT -> 2;
                };
            case Stdlib.Signature.MapGeneric map ->
                switch (map) {
                  case EMPTY -> 0;
                  case LEN, KEYS, VALUES -> 1;
                  case GET, REMOVE, CONTAINS_KEY -> 2;
                  case PUT -> 3;
                };
            case Stdlib.Signature.SetGeneric set ->
                switch (set) {
                  case EMPTY -> 0;
                  case OF, LEN, TO_LIST -> 1;
                  case ADD, REMOVE, CONTAINS -> 2;
                };
          };
      boolean matched =
          Arrays.stream(owner.getMethods())
              .anyMatch(
                  (Method m) ->
                      Modifier.isStatic(m.getModifiers())
                          && m.getName().equals(methodName)
                          && m.getParameterCount() == arity
                          && (m.getReturnType() == void.class) == fn.voidReturn());
      assertTrue(matched, "Missing or incompatible runtime method for " + fn.javaTarget());
    }
  }
}
