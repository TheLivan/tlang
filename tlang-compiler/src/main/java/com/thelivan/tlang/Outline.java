package com.thelivan.tlang;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.Expression;
import com.thelivan.tlang.ast.Parameter;
import com.thelivan.tlang.ast.TypeRef;
import com.thelivan.tlang.ast.Variant;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.diag.Span;
import com.thelivan.tlang.lexer.Lexer;
import com.thelivan.tlang.lexer.Token;
import com.thelivan.tlang.lexer.TokenKind;
import java.util.List;
import java.util.stream.Collectors;

/** Renders declaration signatures for normal and compact outlines. */
final class Outline {
  private Outline() {}

  static String signature(Declaration declaration, Problems source, boolean compact) {
    if (compact) {
      return compact(declaration, source);
    }
    return switch (declaration) {
      case Declaration.Struct struct -> source.text(struct.span());
      case Declaration.Sum sum -> source.text(sum.span());
      case Declaration.Function fn ->
          source.text(before(fn.span(), fn.body().span())).stripTrailing();
      case Declaration.Const constant -> constHeader(constant, source);
    };
  }

  private static Span before(Span decl, Span body) {
    return new Span(decl.startLine(), decl.startCol(), body.startLine(), body.startCol());
  }

  private static String constHeader(Declaration.Const constant, Problems source) {
    String prefix = source.text(before(constant.span(), constant.value().span()));
    // A comment on either side of the assignment can contain '='.
    var lexer = new Lexer("", prefix, new DiagnosticBag());
    for (Token token = lexer.next(); token.kind() != TokenKind.EOF; token = lexer.next()) {
      if (token.kind() == TokenKind.EQUAL) {
        Span head = new Span(1, 1, token.span().startLine(), token.span().startCol());
        return new Problems("", prefix, new DiagnosticBag()).text(head).stripTrailing();
      }
    }
    throw new IllegalStateException("Missing assignment in a parsed constant");
  }

  private static String compact(Declaration declaration, Problems source) {
    String visibility = declaration.exported() ? "pub " : "";
    return switch (declaration) {
      case Declaration.Struct struct ->
          visibility
              + "record "
              + struct.name().value()
              + typeParams(struct.typeParams())
              + " "
              + braced(parameters(struct.fields()));
      case Declaration.Sum sum ->
          visibility
              + "enum "
              + sum.name().value()
              + typeParams(sum.typeParams())
              + " "
              + braced(
                  sum.variants().stream().map(Outline::variant).collect(Collectors.joining(" | ")));
      case Declaration.Function fn -> compactFunction(visibility, fn, source);
      case Declaration.Const c -> visibility + "let " + c.name().value() + ": " + typeRef(c.type());
    };
  }

  private static String compactFunction(
      String visibility, Declaration.Function fn, Problems source) {
    var out = new StringBuilder();
    out.append(visibility)
        .append(fn.io() ? "io fn " : "fn ")
        .append(fn.name().value())
        .append(typeParams(fn.typeParams()))
        .append('(')
        .append(parameters(fn.parameters()))
        .append(") -> ")
        .append(typeRef(fn.result()));
    for (Expression condition : fn.requires()) {
      out.append(" requires ").append(oneLine(source.text(condition.span())));
    }
    for (Expression condition : fn.ensures()) {
      out.append(" ensures ").append(oneLine(source.text(condition.span())));
    }
    return out.toString();
  }

  private static String braced(String body) {
    return body.isEmpty() ? "{}" : "{ " + body + " }";
  }

  private static String variant(Variant variant) {
    if (variant.fields().isEmpty()) {
      return variant.name().value();
    }
    return variant.name().value() + "(" + parameters(variant.fields()) + ")";
  }

  private static String parameters(List<Parameter> parameters) {
    return parameters.stream().map(Outline::parameter).collect(Collectors.joining(", "));
  }

  private static String parameter(Parameter parameter) {
    return parameter.name().value() + ": " + typeRef(parameter.type());
  }

  private static String typeParams(List<Token> typeParams) {
    if (typeParams.isEmpty()) {
      return "";
    }
    return typeParams.stream().map(Token::value).collect(Collectors.joining(", ", "[", "]"));
  }

  private static String typeRef(TypeRef type) {
    String name =
        type.qualifier().isPresent()
            ? type.qualifier().get().value() + "." + type.name().value()
            : type.name().value();
    if (type.arguments().isEmpty()) {
      return name;
    }
    if (type.qualifier().isEmpty() && (name.equals("Fn") || name.equals("IoFn"))) {
      int last = type.arguments().size() - 1;
      String params =
          type.arguments().subList(0, last).stream()
              .map(Outline::typeRef)
              .collect(Collectors.joining(", ", "(", ")"));
      return name + params + " -> " + typeRef(type.arguments().get(last));
    }
    return name
        + type.arguments().stream()
            .map(Outline::typeRef)
            .collect(Collectors.joining(", ", "[", "]"));
  }

  // Only collapse gaps between tokens. The lexer already handles nested comments,
  // interpolations and significant spaces inside string literals.
  private static String oneLine(String text) {
    var lexer = new Lexer("", text, new DiagnosticBag());
    var out = new StringBuilder();
    Token previous = null;
    for (Token token = lexer.next(); token.kind() != TokenKind.EOF; token = lexer.next()) {
      if (token.kind() == TokenKind.NL) {
        out.append(" | ");
      } else {
        if (previous != null
            && previous.kind() != TokenKind.NL
            && previous.kind() != TokenKind.INTERPOLATION_START
            && token.kind() != TokenKind.INTERPOLATION_END
            && (previous.span().endLine() != token.span().startLine()
                || previous.span().endCol() != token.span().startCol())) {
          out.append(' ');
        }
        out.append(token.value());
      }
      previous = token;
    }
    return out.toString();
  }
}
