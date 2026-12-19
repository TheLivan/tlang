package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;

public record Propagate(Expression operand, Span span) implements Expression {}
