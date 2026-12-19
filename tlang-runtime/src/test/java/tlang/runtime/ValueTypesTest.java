package tlang.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ValueTypesTest {

  @Test
  void rejectsNullsAtBoundary() {
    assertThrows(NullPointerException.class, () -> new Option.Some<String>(null));
    assertThrows(NullPointerException.class, () -> new Result.Ok<String, String>(null));
    assertThrows(NullPointerException.class, () -> new Result.Err<String, String>(null));
  }

  @Test
  void matchesOptionByPattern() {
    Option<Integer> some = new Option.Some<>(42);
    Option<Integer> none = new Option.None<>();

    int present =
        switch (some) {
          case Option.Some<Integer>(Integer value) -> value;
          case Option.None<Integer>() -> -1;
        };
    int empty =
        switch (none) {
          case Option.Some<Integer>(Integer value) -> value;
          case Option.None<Integer>() -> -1;
        };
    assertEquals(42, present);
    assertEquals(-1, empty);
  }

  @Test
  void matchesResultByPattern() {
    Result<Integer, String> ok = new Result.Ok<>(7);
    Result<Integer, String> err = new Result.Err<>("failed");

    assertEquals(
        "ok:7",
        switch (ok) {
          case Result.Ok<Integer, String>(Integer value) -> "ok:" + value;
          case Result.Err<Integer, String>(String error) -> "err:" + error;
        });
    assertEquals(
        "err:failed",
        switch (err) {
          case Result.Ok<Integer, String>(Integer value) -> "ok:" + value;
          case Result.Err<Integer, String>(String error) -> "err:" + error;
        });
  }
}
