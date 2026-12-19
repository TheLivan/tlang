package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;

public record ErrorExpression(Span span) implements Expression {}
