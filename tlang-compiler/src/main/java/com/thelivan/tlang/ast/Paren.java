package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;

public record Paren(Expression expression, Span span) implements Expression {}
