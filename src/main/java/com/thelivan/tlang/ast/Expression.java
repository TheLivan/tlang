package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;

public sealed interface Expression
    permits Literal, Unary, Binary, Paren, ErrorExpression {

  Span span();
}
