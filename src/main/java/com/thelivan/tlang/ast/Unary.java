package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;

public record Unary(UnaryOp operation, Expression expression, Span span) implements Expression {}
