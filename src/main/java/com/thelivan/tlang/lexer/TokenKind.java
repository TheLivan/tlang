package com.thelivan.tlang.lexer;

public enum TokenKind {
  INT, FLOAT, IDENT,
  PLUS, MINUS, STAR, SLASH, PERCENT,
  LEFT_PAREN, RIGHT_PAREN,
  ERROR, EOF
}
