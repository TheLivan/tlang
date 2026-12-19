package com.thelivan.tlang.ast;

import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Token;

public record Member(Expression target, Token name, Span span) implements Expression {}
