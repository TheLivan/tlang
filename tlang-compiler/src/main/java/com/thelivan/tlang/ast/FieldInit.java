package com.thelivan.tlang.ast;

import com.thelivan.tlang.lexer.Token;

public record FieldInit(Token name, Expression value) {}
