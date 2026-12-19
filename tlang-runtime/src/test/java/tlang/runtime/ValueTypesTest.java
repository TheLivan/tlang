package tlang.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ValueTypesTest {
  @Test
  void listTakesAnImmutableSnapshot() {
    var original = new ArrayList<>(List.of(1L));
    var list = new TList<>(original);
    original.clear();
    assertEquals(List.of(1L), list.values());
    assertThrows(UnsupportedOperationException.class, () -> list.values().clear());
  }

  @Test
  void showsNestedValues() {
    var nestedOk = new Option.Some<>(new Result.Ok<>(3L));
    var nestedErr = new Result.Err<>(new Option.None<>());
    var list = new TList<>(List.of(nestedOk, nestedErr));
    assertEquals("Unit", Unit.INSTANCE.toString());
    assertEquals("Unit", TRuntime.show(Unit.INSTANCE));
    assertEquals("Some(Ok(3))", nestedOk.toString());
    assertEquals("Some(Ok(3))", TRuntime.show(nestedOk));
    assertEquals("Err(None)", nestedErr.toString());
    assertEquals("Err(None)", TRuntime.show(nestedErr));
    assertEquals("[Some(Ok(3)), Err(None)]", list.toString());
    assertEquals("[Some(Ok(3)), Err(None)]", TRuntime.show(list));
  }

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
