package com.thelivan.tlang.diag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DiagnosticTest {
  @ParameterizedTest
  @CsvSource({"0,1,1,1", "1,0,1,1", "1,1,0,1", "1,1,2,0", "2,1,1,5", "2,5,2,4"})
  void rejectsInvalidRanges(int startLine, int startCol, int endLine, int endCol) {
    assertThrows(
        IllegalArgumentException.class, () -> new Span(startLine, startCol, endLine, endCol));
  }

  @Test
  void spansMayEndAtAnEmptyEofOnALaterLine() {
    var start = new Span(1, 5, 1, 8);
    var eof = new Span(2, 1, 2, 1);
    assertEquals(new Span(1, 5, 2, 1), start.through(eof));
  }

  @Test
  void diagnosticTakesImmutableSnapshotsOfCandidatesAndFixes() {
    var span = new Span(1, 4, 1, 5);
    var fix = new SuggestedFix("Remove semicolon", new TextEdit(span, ""));
    var candidates = new ArrayList<>(List.of("foo"));
    var fixes = new ArrayList<>(List.of(fix));
    var diagnostic =
        new Diagnostic(
            ErrorCode.E003_SEMICOLON_FORBIDDEN,
            Severity.ERROR,
            "test.tl",
            span,
            "Semicolons are forbidden",
            "",
            ";",
            candidates,
            fixes);

    candidates.clear();
    fixes.clear();
    assertEquals(List.of("foo"), diagnostic.candidates());
    assertEquals(List.of(fix), diagnostic.suggestedFixes());
    assertThrows(UnsupportedOperationException.class, () -> diagnostic.candidates().clear());
    assertThrows(UnsupportedOperationException.class, () -> diagnostic.suggestedFixes().clear());
  }

  @Test
  void bagDistinguishesErrorsFromWarningsAndPreservesEarlierSnapshots() {
    var bag = new DiagnosticBag();
    var span = new Span(1, 1, 1, 2);
    var warning =
        new Diagnostic(
            ErrorCode.E004_SYNTAX_ERROR,
            Severity.WARNING,
            "test.tl",
            span,
            "Warning",
            "",
            "",
            List.of(),
            List.of());
    bag.add(warning);
    assertFalse(bag.hasErrors());
    var snapshot = bag.diagnostics();

    var error =
        new Diagnostic(
            ErrorCode.E001_UNEXPECTED_CHAR,
            Severity.ERROR,
            "test.tl",
            span,
            "Unexpected character '@'",
            "",
            "@",
            List.of(),
            List.of());
    bag.add(error);
    assertTrue(bag.hasErrors());
    assertEquals(List.of(warning), snapshot);
    assertEquals(List.of(warning, error), bag.diagnostics());
    assertThrows(UnsupportedOperationException.class, snapshot::clear);
  }
}
