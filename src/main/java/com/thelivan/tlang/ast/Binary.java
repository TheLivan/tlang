package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;

public record Binary(Expression left, BinaryOp operation, Expression right, Span span)
    implements Expression {}
