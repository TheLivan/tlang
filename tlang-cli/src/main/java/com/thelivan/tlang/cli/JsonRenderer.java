package com.thelivan.tlang.cli;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.Severity;
import java.util.List;
import java.util.Locale;

final class JsonRenderer {
  private record Report(boolean ok, long durationMs, List<Diagnostic> diagnostics) {}

  private static final Gson GSON =
      new GsonBuilder()
          .registerTypeAdapter(
              Severity.class,
              (JsonSerializer<Severity>)
                  (severity, type, context) ->
                      new JsonPrimitive(severity.name().toLowerCase(Locale.ROOT)))
          .disableHtmlEscaping()
          .setPrettyPrinting()
          .create();

  private JsonRenderer() {}

  static String renderCheck(boolean ok, long durationMs, List<Diagnostic> diagnostics) {
    return GSON.toJson(new Report(ok, Math.max(0L, durationMs), diagnostics));
  }
}
