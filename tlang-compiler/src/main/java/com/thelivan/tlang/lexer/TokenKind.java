package com.thelivan.tlang.lexer;

public enum TokenKind {
  INT,
  FLOAT,
  IDENT,
  TYPE_IDENT,
  BOOL,
  STRING,
  STRING_START,
  STRING_TEXT,
  STRING_END,
  INTERPOLATION_START,
  INTERPOLATION_END,
  COMMENT,
  NL,
  PLUS,
  MINUS,
  STAR,
  SLASH,
  PERCENT,
  BANG,
  LESS,
  LESS_EQUAL,
  GREATER,
  GREATER_EQUAL,
  EQUAL_EQUAL,
  BANG_EQUAL,
  AND_AND,
  OR_OR,
  PIPE,
  LEFT_PAREN,
  RIGHT_PAREN,
  LEFT_BRACKET,
  RIGHT_BRACKET,
  LEFT_BRACE,
  RIGHT_BRACE,
  MAP_OPEN,
  DOT,
  COLON,
  COMMA,
  EQUAL,
  ARROW,
  QUESTION,
  MODULE,
  IMPORT,
  PUB,
  RECORD,
  ENUM,
  FN,
  IO,
  LET,
  VAR,
  WITH,
  IF,
  ELSE,
  MATCH,
  FOR,
  IN,
  WHILE,
  RETURN,
  REQUIRES,
  ENSURES,
  TEST,
  ASSERT,
  ERROR,
  EOF;

  public boolean endsOperand() {
    return switch (this) {
      case INT,
          FLOAT,
          BOOL,
          STRING,
          STRING_END,
          IDENT,
          TYPE_IDENT,
          RIGHT_PAREN,
          RIGHT_BRACKET,
          RIGHT_BRACE,
          QUESTION ->
          true;
      default -> false;
    };
  }

  public boolean continuesLine(boolean afterOperand) {
    if (this == MINUS) {
      return afterOperand;
    }
    return switch (this) {
      case COLON,
          DOT,
          ARROW,
          EQUAL,
          WITH,
          PLUS,
          STAR,
          SLASH,
          PERCENT,
          EQUAL_EQUAL,
          BANG_EQUAL,
          LESS,
          LESS_EQUAL,
          GREATER,
          GREATER_EQUAL,
          AND_AND,
          OR_OR,
          PIPE ->
          true;
      default -> false;
    };
  }

  static TokenKind word(String text) {
    return switch (text) {
      case "module" -> MODULE;
      case "import" -> IMPORT;
      case "pub" -> PUB;
      case "record" -> RECORD;
      case "enum" -> ENUM;
      case "fn" -> FN;
      case "io" -> IO;
      case "let" -> LET;
      case "var" -> VAR;
      case "with" -> WITH;
      case "if" -> IF;
      case "else" -> ELSE;
      case "match" -> MATCH;
      case "for" -> FOR;
      case "in" -> IN;
      case "while" -> WHILE;
      case "return" -> RETURN;
      case "requires" -> REQUIRES;
      case "ensures" -> ENSURES;
      case "test" -> TEST;
      case "assert" -> ASSERT;
      case "true", "false" -> BOOL;
      default -> text.charAt(0) >= 'A' && text.charAt(0) <= 'Z' ? TYPE_IDENT : IDENT;
    };
  }
}
