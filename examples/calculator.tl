module calculator

import std.io
import std.list
import std.str

record Parser {
  chars: List[Str],
  pos: Int,
}

record Parsed {
  value: Float,
  parser: Parser,
}

fn charAt(chars: List[Str], index: Int) -> Str {
  match list.get(chars, index) {
    Some(c) -> c
    None -> ""
  }
}

fn skipWhitespace(p: Parser) -> Parser {
  var pos = p.pos
  var going = true
  while going {
    if pos < list.len(p.chars) && str.isEmpty(str.trim(charAt(p.chars, pos))) {
      pos = pos + 1
    } else {
      going = false
    }
  }
  Parser { chars: p.chars, pos: pos }
}

fn parseNumber(p: Parser) -> Result[Parsed, Str] {
  var pos = p.pos
  var parts: List[Str] = []
  var seenDot = false
  var going = true
  while going {
    let c = charAt(p.chars, pos)
    let digit = str.len(c) == 1 && str.contains("0123456789", c)
    if pos < list.len(p.chars) && digit {
      parts = list.push(parts, c)
      pos = pos + 1
    } else if pos < list.len(p.chars) && c == "." && !seenDot {
      seenDot = true
      parts = list.push(parts, c)
      pos = pos + 1
    } else {
      going = false
    }
  }
  if list.isEmpty(parts) {
    Err("expected a number")
  } else {
    let value = str.parseFloat(str.join(parts, ""))?
    Ok(Parsed { value: value, parser: Parser { chars: p.chars, pos: pos } })
  }
}

fn parseFactor(p: Parser) -> Result[Parsed, Str] {
  let start = skipWhitespace(p)
  if start.pos >= list.len(start.chars) {
    Err("unexpected end of input")
  } else {
    let c = charAt(start.chars, start.pos)
    if c == "+" {
      parseFactor(Parser { chars: start.chars, pos: start.pos + 1 })
    } else if c == "-" {
      let inner = parseFactor(Parser { chars: start.chars, pos: start.pos + 1 })?
      Ok(Parsed { value: 0.0 - inner.value, parser: inner.parser })
    } else if c == "(" {
      let inner = parseExpression(Parser { chars: start.chars, pos: start.pos + 1 })?
      let after = skipWhitespace(inner.parser)
      if charAt(after.chars, after.pos) == ")" {
        Ok(
          Parsed {
            value: inner.value,
            parser: Parser { chars: after.chars, pos: after.pos + 1 },
          },
        )
      } else {
        Err("expected ')'")
      }
    } else if str.len(c) == 1 && (str.contains("0123456789", c) || c == ".") {
      parseNumber(start)
    } else {
      Err("unexpected character: ${c}")
    }
  }
}

fn parseTerm(p: Parser) -> Result[Parsed, Str] {
  let first = parseFactor(p)?
  var value = first.value
  var parser = first.parser
  var going = true
  while going {
    let after = skipWhitespace(parser)
    let c = charAt(after.chars, after.pos)
    if after.pos < list.len(after.chars) && (c == "*" || c == "/") {
      let rhs = parseFactor(Parser { chars: after.chars, pos: after.pos + 1 })?
      if c == "*" {
        value = value * rhs.value
      } else if rhs.value == 0.0 {
        return Err("division by zero")
      } else {
        value = value / rhs.value
      }
      parser = rhs.parser
    } else {
      going = false
    }
  }
  Ok(Parsed { value: value, parser: parser })
}

fn parseExpression(p: Parser) -> Result[Parsed, Str] {
  let first = parseTerm(p)?
  var value = first.value
  var parser = first.parser
  var going = true
  while going {
    let after = skipWhitespace(parser)
    let c = charAt(after.chars, after.pos)
    if after.pos < list.len(after.chars) && (c == "+" || c == "-") {
      let rhs = parseTerm(Parser { chars: after.chars, pos: after.pos + 1 })?
      if c == "+" {
        value = value + rhs.value
      } else {
        value = value - rhs.value
      }
      parser = rhs.parser
    } else {
      going = false
    }
  }
  Ok(Parsed { value: value, parser: parser })
}

pub fn calculate(line: Str) -> Result[Float, Str] {
  let chars = str.split(str.trim(line), "")
  let parsed = parseExpression(Parser { chars: chars, pos: 0 })?
  let rest = skipWhitespace(parsed.parser)
  if rest.pos < list.len(rest.chars) {
    Err("unexpected character: ${charAt(rest.chars, rest.pos)}")
  } else {
    Ok(parsed.value)
  }
}

io fn main() {
  io.println("Calculator. Enter an expression or 'exit'")
  var running = true
  while running {
    let line = match io.readLine() {
      Ok(s) -> s
      Err(_) -> {
        running = false
        ""
      }
    }
    if running {
      if str.trim(line) == "exit" {
        running = false
      } else if !str.isEmpty(str.trim(line)) {
        match calculate(line) {
          Ok(v) -> io.println("= ${v}")
          Err(e) -> io.println("error: ${e}")
        }
      }
    }
  }
}

test "respects precedence and parentheses" {
  assert calculate("2 + 3 * 4") == Ok(14.0)
  assert calculate("(2 + 3) * 4") == Ok(20.0)
  assert calculate("2 * (3 + (4 - 1))") == Ok(12.0)
}

test "handles unary signs, decimals and spaces" {
  assert calculate("-2.5 * -4") == Ok(10.0)
  assert calculate(" 10 / 4 ") == Ok(2.5)
  assert calculate("2 * -(3 + 1)") == Ok(-8.0)
}

test "reports errors" {
  assert calculate("1 / 0") == Err("division by zero")
  assert calculate("(1 + 2") == Err("expected ')'")
  assert calculate("1 +") == Err("unexpected end of input")
  assert calculate("2 $ 3") == Err("unexpected character: $")
}
