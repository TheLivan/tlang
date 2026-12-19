package com.thelivan.tlang.diag;

/** One-based, end-exclusive range. Columns count Unicode code points. */
public record Span(int startLine, int startCol, int endLine, int endCol) {
  public Span {
    if (startLine < 1 || startCol < 1 || endLine < 1 || endCol < 1) {
      throw new IllegalArgumentException("Line and column numbers start at 1");
    }
    if (endLine < startLine || (endLine == startLine && endCol < startCol)) {
      throw new IllegalArgumentException("Span end precedes its start");
    }
  }

  public Span through(Span last) {
    return new Span(startLine, startCol, last.endLine, last.endCol);
  }
}
