package com.thelivan.tlang.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.ast.Binary;
import com.thelivan.tlang.ast.Call;
import com.thelivan.tlang.ast.InterpolatedString;
import com.thelivan.tlang.ast.ListLiteral;
import com.thelivan.tlang.ast.MapLiteral;
import com.thelivan.tlang.ast.Member;
import com.thelivan.tlang.ast.Name;
import com.thelivan.tlang.ast.Pipe;
import com.thelivan.tlang.ast.Propagate;
import com.thelivan.tlang.ast.RecordLiteral;
import com.thelivan.tlang.ast.Unary;
import com.thelivan.tlang.ast.Update;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CompositeExpressionTest {
  private static <T> T parse(Class<T> type, String source) {
    var result = Parser.parse(source);
    assertTrue(result.diagnostics().isEmpty(), () -> result.diagnostics().toString());
    return assertInstanceOf(type, result.expression());
  }

  @Test
  void postfixOperationsBindMoreTightlyThanUnaryOperators() {
    var root = parse(Unary.class, "-ledger.find(id)?.balance");
    var balance = assertInstanceOf(Member.class, root.expression());
    assertEquals("balance", balance.name().value());
    var propagate = assertInstanceOf(Propagate.class, balance.target());
    assertEquals(new Span(1, 2, 1, 18), propagate.span());
    var call = assertInstanceOf(Call.class, propagate.operand());
    assertEquals("find", assertInstanceOf(Member.class, call.callee()).name().value());
    assertEquals(
        "id", assertInstanceOf(Name.class, call.arguments().getFirst()).identifier().value());
  }

  @Test
  void pipeTakesTheWholeExpressionAsItsInputAndChainsToTheLeft() {
    var second = parse(Pipe.class, "a + b\n |> m.f(1,) |> g()");
    var first = assertInstanceOf(Pipe.class, second.input());
    assertInstanceOf(Binary.class, first.input());
    assertInstanceOf(Member.class, first.step().callee());
    assertEquals(1, first.step().arguments().size());
    assertTrue(second.step().arguments().isEmpty());
  }

  @Test
  void recordConstructionAndCopyKeepTheirOwnFields() {
    var update = parse(Update.class, "app.User { id: 1\nname: \"A\" } with { id: 2, }");
    var record = assertInstanceOf(RecordLiteral.class, update.target());
    assertEquals(2, record.fields().size());
    assertEquals("name", record.fields().getLast().name().value());
    assertEquals("id", update.fields().getFirst().name().value());
  }

  @Test
  void parsesCollectionsInsideInterpolationAndResumesTheOuterString() {
    var string = parse(InterpolatedString.class, "\"items=${#{\"x\": [1, 2,],}}; ${n + 1}!\"");
    assertEquals(5, string.parts().size());
    var embedded = assertInstanceOf(InterpolatedString.Embedded.class, string.parts().get(1));
    var map = assertInstanceOf(MapLiteral.class, embedded.expression());
    var list = assertInstanceOf(ListLiteral.class, map.entries().getFirst().value());
    assertEquals(2, list.elements().size());
    assertEquals(
        "!",
        assertInstanceOf(InterpolatedString.Text.class, string.parts().getLast()).token().value());
  }

  @Test
  void nestedStringAndMapDelimitersDoNotEndInterpolation() {
    var result = parse(InterpolatedString.class, "\"${f(\"inner ${x}\", #{1: 2})}\"");
    var embedded = assertInstanceOf(InterpolatedString.Embedded.class, result.parts().getFirst());
    var call = assertInstanceOf(Call.class, embedded.expression());
    assertInstanceOf(InterpolatedString.class, call.arguments().getFirst());
  }

  @Test
  void acceptsNestedModulePathsAndCallsBeforeTypeChecking() {
    var record = parse(RecordLiteral.class, "wallet.ledger.TransferErr.Frozen {}");
    assertEquals("Frozen", assertInstanceOf(Member.class, record.type()).name().value());
    parse(Call.class, "io.println(\"Ready\")");
    // The grammar permits a call on any primary. The type checker rejects a non-function.
    parse(Call.class, "2(3)");
  }

  @Test
  void keepsSeparateIssuesAndDoesNotRepeatAnUnterminatedInterpolation() {
    var errors = Parser.parse("f(1, &&, #)").diagnostics();
    assertEquals(2, errors.size());
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, errors.getFirst().code());
    assertEquals(ErrorCode.E001_UNEXPECTED_CHAR, errors.getLast().code());

    var unfinished = Parser.parse("\"a${").diagnostics();
    assertEquals(1, unfinished.size());
    assertEquals(ErrorCode.E002_UNTERMINATED_LITERAL, unfinished.getFirst().code());
    assertEquals(new Span(1, 3, 1, 5), unfinished.getFirst().span());
  }

  @Test
  void parsesNestedCallsAndTemplatesWithoutGrowingTheJavaStack() {
    int depth = 10_000;
    String calls = "f(".repeat(depth) + "0" + ")".repeat(depth);
    assertEquals(new Span(1, 1, 1, calls.length() + 1), parse(Call.class, calls).span());
    String nested = "\"${".repeat(depth) + "1" + "}\"".repeat(depth);
    assertEquals(
        new Span(1, 1, 1, nested.length() + 1), parse(InterpolatedString.class, nested).span());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "a[0]",
        "f(,)",
        "f(1,,2)",
        "f(1 2)",
        "obj.",
        "a |> f",
        "a |> f + 2",
        "a |> f() + 2",
        "a |> (f)(2)",
        "a\n(1)",
        "[1\n2]",
        "#{1 2}",
        "user with { bad }",
        "Bad { x: }",
        "\"${}\"",
        "\"${1 2}\""
      })
  void malformedConstructsAreDiagnosed(String source) {
    var errors = Parser.parse(source).diagnostics();
    assertFalse(errors.isEmpty(), source);
    assertEquals(ErrorCode.E004_SYNTAX_ERROR, errors.getFirst().code(), source);
  }
}
