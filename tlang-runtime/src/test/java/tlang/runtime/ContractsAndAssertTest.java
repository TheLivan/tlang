package tlang.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContractsAndAssertTest {
  record Account(String name, long balance, boolean failed) {}

  record Badge(String label) {}

  record Empty() {}

  @Test
  void panicExceptionKeepsLegacyConstructor() {
    var error = new TPanicException("boom");
    assertEquals("boom", error.getMessage());
    assertEquals("PANIC", error.kind());
    assertEquals("", error.file());
    assertEquals(0, error.line());
    assertEquals("", error.expression());
    assertEquals("", error.left());
    assertEquals("", error.right());
    assertNull(error.diff());
  }

  @Test
  void contractsPassAndFail() {
    assertDoesNotThrow(() -> Contracts.require(true, "a.tl", 1, "x > 0"));
    assertDoesNotThrow(() -> Contracts.ensure(true, "a.tl", 9, "result > 0"));

    var req =
        assertThrows(TPanicException.class, () -> Contracts.require(false, "a.tl", 4, "x > 0"));
    assertEquals("CONTRACT_VIOLATION", req.kind());
    assertEquals("Precondition failed: x > 0", req.getMessage());
    assertEquals("a.tl", req.file());
    assertEquals(4, req.line());
    assertEquals("x > 0", req.expression());

    var ens =
        assertThrows(TPanicException.class, () -> Contracts.ensure(false, "a.tl", 12, "n >= 0"));
    assertEquals("CONTRACT_VIOLATION", ens.kind());
    assertEquals("Postcondition failed: n >= 0", ens.getMessage());
    assertEquals("a.tl", ens.file());
    assertEquals(12, ens.line());
    assertEquals("n >= 0", ens.expression());
  }

  @Test
  void assertTruePassesAndFailsWithDefaultsAndCustomMessage() {
    assertDoesNotThrow(() -> PowerAssert.assertTrue(true, "a.tl", 1, "ok", null));

    var defaulted =
        assertThrows(
            TPanicException.class, () -> PowerAssert.assertTrue(false, "a.tl", 2, "ok", null));
    assertEquals("ASSERTION_FAILED", defaulted.kind());
    assertEquals("Assertion failed: ok", defaulted.getMessage());
    assertEquals("a.tl", defaulted.file());
    assertEquals(2, defaulted.line());
    assertEquals("ok", defaulted.expression());
    assertEquals("false", defaulted.left());
    assertEquals("true", defaulted.right());
    assertNull(defaulted.diff());

    var custom =
        assertThrows(
            TPanicException.class,
            () -> PowerAssert.assertTrue(false, "a.tl", 3, "ok", "broken invariant"));
    assertEquals("broken invariant", custom.getMessage());

    var empty =
        assertThrows(
            TPanicException.class, () -> PowerAssert.assertTrue(false, "a.tl", 3, "ok", ""));
    assertEquals("Assertion failed: ok", empty.getMessage());
  }

  @Test
  void assertComparisonPassesAndFailsWithStructuredDiff() {
    assertDoesNotThrow(
        () -> PowerAssert.assertComparison(true, 1L, 1L, "==", "a.tl", 1, "x == y", null));

    var left = new Option.Some<>(new Account("alice", 1000L, false));
    var right = new Option.Some<>(new Account("alice", 700L, false));
    var failed =
        assertThrows(
            TPanicException.class,
            () ->
                PowerAssert.assertComparison(
                    false, left, right, "==", "a.tl", 5, "balance == 700", null));
    assertEquals("ASSERTION_FAILED", failed.kind());
    assertEquals("Assertion failed: balance == 700", failed.getMessage());
    assertEquals("a.tl", failed.file());
    assertEquals(5, failed.line());
    assertEquals("balance == 700", failed.expression());
    assertEquals("Some(Account { name: \"alice\", balance: 1000, failed: false })", failed.left());
    assertEquals("Some(Account { name: \"alice\", balance: 700, failed: false })", failed.right());
    assertEquals(new PowerAssert.Diff("Some.value.balance", 1000L, 700L), failed.diff());

    var nonEquality =
        assertThrows(
            TPanicException.class,
            () -> PowerAssert.assertComparison(false, 1L, 2L, "<", "a.tl", 6, "1 < 2", "too slow"));
    assertEquals("too slow", nonEquality.getMessage());
    assertEquals("1", nonEquality.left());
    assertEquals("2", nonEquality.right());
    assertNull(nonEquality.diff());

    var blank =
        assertThrows(
            TPanicException.class,
            () -> PowerAssert.assertComparison(false, 1L, 2L, "<", "a.tl", 6, "1 < 2", "   "));
    assertEquals("Assertion failed: 1 < 2", blank.getMessage());
  }

  @Test
  void diffReturnsNullForEqualValues() {
    assertNull(PowerAssert.diff(1L, 1L));
    assertNull(
        PowerAssert.diff(
            new Option.Some<>(new Account("alice", 1000L, false)),
            new Option.Some<>(new Account("alice", 1000L, false))));
    assertNull(PowerAssert.diff(new TList<>(List.of(1L, 2L)), new TList<>(List.of(1L, 2L))));
  }

  @Test
  void diffsResults() {
    assertEquals(
        new PowerAssert.Diff("Ok.value.balance", 1000L, 700L),
        PowerAssert.diff(
            new Result.Ok<Account, String>(new Account("alice", 1000L, false)),
            new Result.Ok<Account, String>(new Account("alice", 700L, false))));
    assertEquals(
        new PowerAssert.Diff("Err.error.code", 1L, 2L),
        PowerAssert.diff(
            new Result.Err<String, ErrorCode>(new ErrorCode(1L)),
            new Result.Err<String, ErrorCode>(new ErrorCode(2L))));
    assertEquals(
        new PowerAssert.Diff("", new Result.Ok<Long, String>(1L), new Result.Err<Long, Long>(1L)),
        PowerAssert.diff(new Result.Ok<Long, String>(1L), new Result.Err<Long, Long>(1L)));
  }

  record ErrorCode(long code) {}

  @Test
  void diffsListsByElementThenLength() {
    assertEquals(
        new PowerAssert.Diff("[1]", 2L, 3L),
        PowerAssert.diff(new TList<>(List.of(1L, 2L)), new TList<>(List.of(1L, 3L))));
    assertEquals(
        new PowerAssert.Diff("len", 2, 1),
        PowerAssert.diff(new TList<>(List.of(1L, 2L)), new TList<>(List.of(1L))));
    assertEquals(
        new PowerAssert.Diff("len", 1, 2),
        PowerAssert.diff(new TList<>(List.of(1L)), new TList<>(List.of(1L, 2L))));
    assertEquals(
        new PowerAssert.Diff("[0].name", "a", "b"),
        PowerAssert.diff(
            new TList<>(List.of(new Account("a", 1L, false))),
            new TList<>(List.of(new Account("b", 1L, false)))));
  }

  @Test
  void diffsMapsByValueAndMissingKey() {
    var actual = new LinkedHashMap<String, Object>();
    actual.put("a", new Account("alice", 1000L, false));
    actual.put("onlyActual", 1L);
    var expected = new LinkedHashMap<String, Object>();
    expected.put("a", new Account("alice", 700L, false));
    expected.put("onlyExpected", 2L);

    assertEquals(
        new PowerAssert.Diff("[a].balance", 1000L, 700L),
        PowerAssert.diff(new TMap<>(actual), new TMap<>(expected)));

    assertEquals(
        new PowerAssert.Diff("[x]", 1L, null),
        PowerAssert.diff(new TMap<>(Map.of("x", 1L)), new TMap<>(Map.of())));
    assertEquals(
        new PowerAssert.Diff("[y]", null, 2L),
        PowerAssert.diff(new TMap<>(Map.of()), new TMap<>(Map.of("y", 2L))));
  }

  @Test
  void showsUserRecords() {
    assertEquals("hi", TRuntime.show("hi"));
    assertEquals("Some(Ada)", TRuntime.show(new Option.Some<>("Ada")));
    assertEquals(
        "Account { name: \"alice\", balance: 1000, failed: false }",
        TRuntime.show(new Account("alice", 1000L, false)));
    assertEquals(
        "Badge { label: \"quote \\\" and \\\\ slash\" }",
        TRuntime.show(new Badge("quote \" and \\ slash")));
    assertEquals("Empty", TRuntime.show(new Empty()));
    assertEquals(
        "Some(Account { name: \"bob\", balance: 2, failed: true })",
        TRuntime.show(new Option.Some<>(new Account("bob", 2L, true))));
    assertEquals("PrivateRec { n: 7 }", TRuntime.show(new PrivateRec(7L)));
    assertEquals(
        new PowerAssert.Diff("n", 7L, 8L),
        PowerAssert.diff(new PrivateRec(7L), new PrivateRec(8L)));
  }

  private record PrivateRec(long n) {}
}
