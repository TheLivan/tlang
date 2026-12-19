package com.thelivan.tlang.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Severity;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.diag.SuggestedFix;
import com.thelivan.tlang.diag.TextEdit;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class JsonRendererTest {
  @Test
  void rendersSuccessReportWithEmptyDiagnostics() {
    String json = JsonRenderer.renderCheck(true, 12, List.of());
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();

    assertEquals(Set.of("ok", "durationMs", "diagnostics"), root.keySet());
    assertTrue(root.get("ok").getAsBoolean());
    assertEquals(12L, root.get("durationMs").getAsLong());
    assertEquals(0, root.getAsJsonArray("diagnostics").size());
  }

  @Test
  void rendersFullDiagnosticSchemaMatchingSpec() {
    var span = new Span(2, 28, 2, 29);
    var editSpan = new Span(2, 28, 2, 29);
    var error =
        new Diagnostic(
            ErrorCode.E003_SEMICOLON_FORBIDDEN,
            Severity.ERROR,
            "src/demo.tl",
            span,
            "Semicolons are not allowed",
            "newline",
            ";",
            List.of("foo", "bar"),
            List.of(new SuggestedFix("Remove semicolon", new TextEdit(editSpan, ""))));
    var warning =
        new Diagnostic(
            ErrorCode.E004_SYNTAX_ERROR,
            Severity.WARNING,
            "src/demo.tl",
            new Span(1, 1, 1, 2),
            "Sample warning",
            "",
            "",
            List.of(),
            List.of());

    String json = JsonRenderer.renderCheck(false, 38, List.of(error, warning));
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();

    assertEquals(Set.of("ok", "durationMs", "diagnostics"), root.keySet());
    assertFalse(root.get("ok").getAsBoolean());
    assertEquals(38L, root.get("durationMs").getAsLong());

    JsonArray diagnostics = root.getAsJsonArray("diagnostics");
    assertEquals(2, diagnostics.size());

    JsonObject first = diagnostics.get(0).getAsJsonObject();
    assertEquals(
        Set.of(
            "code",
            "severity",
            "file",
            "span",
            "message",
            "expected",
            "found",
            "candidates",
            "suggestedFixes"),
        first.keySet());
    assertEquals("E003_SEMICOLON_FORBIDDEN", first.get("code").getAsString());
    assertEquals("error", first.get("severity").getAsString());
    assertEquals("src/demo.tl", first.get("file").getAsString());
    assertEquals("Semicolons are not allowed", first.get("message").getAsString());
    assertEquals("newline", first.get("expected").getAsString());
    assertEquals(";", first.get("found").getAsString());

    JsonObject spanObj = first.getAsJsonObject("span");
    assertEquals(Set.of("startLine", "startCol", "endLine", "endCol"), spanObj.keySet());
    assertEquals(2, spanObj.get("startLine").getAsInt());
    assertEquals(28, spanObj.get("startCol").getAsInt());
    assertEquals(2, spanObj.get("endLine").getAsInt());
    assertEquals(29, spanObj.get("endCol").getAsInt());

    JsonArray candidates = first.getAsJsonArray("candidates");
    assertEquals(2, candidates.size());
    assertEquals("foo", candidates.get(0).getAsString());
    assertEquals("bar", candidates.get(1).getAsString());

    JsonArray fixes = first.getAsJsonArray("suggestedFixes");
    assertEquals(1, fixes.size());
    JsonObject fixObj = fixes.get(0).getAsJsonObject();
    assertEquals(Set.of("description", "edit"), fixObj.keySet());
    assertEquals("Remove semicolon", fixObj.get("description").getAsString());

    JsonObject editObj = fixObj.getAsJsonObject("edit");
    assertEquals(Set.of("span", "replacement"), editObj.keySet());
    assertEquals("", editObj.get("replacement").getAsString());
    JsonObject editSpanObj = editObj.getAsJsonObject("span");
    assertEquals(Set.of("startLine", "startCol", "endLine", "endCol"), editSpanObj.keySet());
    assertEquals(2, editSpanObj.get("startLine").getAsInt());
    assertEquals(28, editSpanObj.get("startCol").getAsInt());
    assertEquals(2, editSpanObj.get("endLine").getAsInt());
    assertEquals(29, editSpanObj.get("endCol").getAsInt());

    JsonObject second = diagnostics.get(1).getAsJsonObject();
    assertEquals("warning", second.get("severity").getAsString());
    assertEquals(0, second.getAsJsonArray("candidates").size());
    assertEquals(0, second.getAsJsonArray("suggestedFixes").size());
  }

  @Test
  void escapesSpecialJsonCharactersWithoutHtmlEscaping() {
    var span = new Span(1, 1, 1, 2);
    String message = "Bad \"quote\" \\ slash\nline2\t'single' -> <Int>";
    String file = "dir\\file\"name.tl";
    String replacement = "\"${x}\"\n";
    var diagnostic =
        new Diagnostic(
            ErrorCode.E001_UNEXPECTED_CHAR,
            Severity.ERROR,
            file,
            span,
            message,
            "Fn(Int) -> Str",
            "\"\\\t",
            List.of("a\"b"),
            List.of(
                new SuggestedFix(
                    "Use 'interpolation' -> \"${x}\"", new TextEdit(span, replacement))));

    String json = JsonRenderer.renderCheck(false, 0, List.of(diagnostic));

    assertTrue(json.contains("->"));
    assertFalse(json.contains("\\u003e"));
    assertFalse(json.contains("\\u0027"));

    JsonObject first =
        JsonParser.parseString(json)
            .getAsJsonObject()
            .getAsJsonArray("diagnostics")
            .get(0)
            .getAsJsonObject();
    assertEquals(file, first.get("file").getAsString());
    assertEquals(message, first.get("message").getAsString());
    assertEquals("Fn(Int) -> Str", first.get("expected").getAsString());
    assertEquals("\"\\\t", first.get("found").getAsString());
    assertEquals("a\"b", first.getAsJsonArray("candidates").get(0).getAsString());
    assertEquals(
        replacement,
        first
            .getAsJsonArray("suggestedFixes")
            .get(0)
            .getAsJsonObject()
            .getAsJsonObject("edit")
            .get("replacement")
            .getAsString());
  }

  @Test
  void clampsNegativeDurationToZero() {
    String json = JsonRenderer.renderCheck(true, -5, List.of());
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();
    assertEquals(0L, root.get("durationMs").getAsLong());
  }
}
