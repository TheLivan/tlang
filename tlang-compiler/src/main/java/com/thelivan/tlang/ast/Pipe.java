package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;

public record Pipe(Expression input, Call step, Span span) implements Expression {}
