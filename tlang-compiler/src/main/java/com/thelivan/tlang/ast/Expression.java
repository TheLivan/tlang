package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;

public sealed interface Expression
    permits Literal,
        Unary,
        Binary,
        Paren,
        ErrorExpression,
        Name,
        Member,
        Call,
        Propagate,
        Pipe,
        ListLiteral,
        MapLiteral,
        RecordLiteral,
        Update,
        InterpolatedString,
        Block,
        Binding,
        Assign,
        ForLoop,
        WhileLoop,
        Return,
        Assertion,
        Match,
        Conditional,
        Lambda {

  Span span();
}
