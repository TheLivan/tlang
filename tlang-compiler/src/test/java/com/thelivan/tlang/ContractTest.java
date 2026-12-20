package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E101_UNKNOWN_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E106_SHADOWED_BINDING;
import static com.thelivan.tlang.diag.ErrorCode.E109_CYCLIC_CONSTANT;
import static com.thelivan.tlang.diag.ErrorCode.E202_TYPE_MISMATCH;
import static com.thelivan.tlang.diag.ErrorCode.E206_INVALID_TRY_OPERATOR;
import static com.thelivan.tlang.diag.ErrorCode.E303_IMPURE_CONTRACT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
import java.util.List;
import org.junit.jupiter.api.Test;

class ContractTest {
  @Test
  void rejectsIoEvenInContractsOnIoFunctions() {
    var errors =
        Tlang.check(
            "demo.tl",
            """
        module demo
        import std.io
        io fn read() -> Bool { true }
        io fn log()
          requires read()
          ensures { io.println("oops")
            true }
        { io.println("ok") }
        """);
    assertEquals(2, errors.size(), errors.toString());
    assertEquals(new Span(5, 12, 5, 18), errors.getFirst().span());
    assertEquals(new Span(6, 13, 6, 31), errors.getLast().span());
    for (var error : errors) {
      assertEquals(E303_IMPURE_CONTRACT, error.code());
      assertTrue(error.suggestedFixes().isEmpty());
    }
  }

  @Test
  void onlyPostconditionsSeeTheReturnValue() {
    assertEquals(
        List.of(),
        Tlang.check(
            "demo.tl",
            """
        module demo
        fn f(n: Int) -> Int
          requires n > 0
          ensures result >= 0
        { let result = 1
          result }
        fn identity(result: Int) -> Int { result }
        """));
    fails("fn f() requires result\n{}", E101_UNKNOWN_SYMBOL);
    fails("fn f() -> Int ensures true\n{ result }", E101_UNKNOWN_SYMBOL);
    fails("fn f() ensures x\n{ let x = true\n  assert x }", E101_UNKNOWN_SYMBOL);
    fails("fn f(result: Bool) ensures result\n{ assert result }", E106_SHADOWED_BINDING);
  }

  @Test
  void conditionsMustBeBooleanAndCannotExitTheFunction() {
    fails("fn f() requires 1\n{}", E202_TYPE_MISMATCH);
    fails("fn f() ensures result\n{}", E202_TYPE_MISMATCH);
    fails("fn f() requires { return }\n{}", E004_SYNTAX_ERROR);
    fails("fn f() -> Option[Bool] ensures result?\n{ None }", E206_INVALID_TRY_OPERATOR);
  }

  @Test
  void tracksConstantDependenciesThroughContracts() {
    fails("let x: Bool = f()\nfn f() -> Bool ensures x\n{ true }", E109_CYCLIC_CONSTANT);
  }

  private static void fails(String source, ErrorCode code) {
    var errors = Tlang.check("demo.tl", "module demo\n" + source);
    assertEquals(List.of(code), errors.stream().map(e -> e.code()).toList(), errors.toString());
  }
}
