package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E004_SYNTAX_ERROR;
import static com.thelivan.tlang.diag.ErrorCode.E104_DUPLICATE_DECLARATION;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.parser.Parser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.List;

/** Replaces one declaration after parsing both the input and the resulting source file. */
public final class SymbolReplacer {
  private SymbolReplacer() {}

  public static List<Diagnostic> replace(Path path, String selector, String input)
      throws IOException {
    var target = SymbolSelector.parse(selector);
    var bag = new DiagnosticBag();
    var replacement = new Problems("<stdin>", input, bag);
    var parsed = Parser.parseDeclaration(replacement.file(), input, bag);
    if (parsed.isEmpty()) {
      return bag.diagnostics();
    }
    var next = parsed.get();
    if (!next.name().value().equals(target.name())) {
      replacement.report(
          E004_SYNTAX_ERROR,
          next.name().span(),
          "Expected a declaration named '" + target.name() + "'",
          target.name(),
          next.name().value(),
          List.of());
      return bag.diagnostics();
    }

    Path file = path;
    if (Files.isDirectory(path)) {
      file = path.resolve(target.module().replace('.', '/') + ".tl");
      if (Files.notExists(file)) {
        return target.unknownModule();
      }
      if (!file.toRealPath().startsWith(path.toRealPath())) {
        throw new IOException("Module resolves outside the source directory: " + file);
      }
    }
    if (!Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)
        .isRegularFile()) {
      throw new IOException("Expected a regular source file: " + file);
    }
    String original = Files.readString(file);
    var source = new Problems(file.toString(), original, bag);
    var module = Parser.parseModule(source.file(), original, bag);
    if (bag.hasErrors()) {
      return bag.diagnostics();
    }
    if (!module.name().equals(target.module())) {
      return target.unknownModule();
    }
    var matches =
        module.declarations().stream().filter(d -> d.name().value().equals(target.name())).toList();
    if (matches.isEmpty()) {
      return target.unknown(module.declarations().stream().map(d -> d.name().value()).toList());
    }
    if (matches.size() > 1) {
      source.error(
          E104_DUPLICATE_DECLARATION,
          matches.get(1).name().span(),
          "Ambiguous declaration '" + target.name() + "'");
      return bag.diagnostics();
    }

    String updated = source.replace(matches.getFirst().span(), replacement.text(next.span()));
    if (!updated.equals(original)) {
      Parser.parseModule(source.file(), updated, bag);
      if (!bag.hasErrors()) {
        writeAtomically(file, original, updated);
      }
    }
    return bag.diagnostics();
  }

  static void writeAtomically(Path file, String original, String updated) throws IOException {
    Path temp = Files.createTempFile(file.toAbsolutePath().getParent(), ".tlang-", ".tmp");
    try {
      Files.writeString(temp, updated);
      var posix = Files.getFileAttributeView(file, PosixFileAttributeView.class);
      if (posix != null) {
        Files.setPosixFilePermissions(temp, posix.readAttributes().permissions());
      }
      // Do not overwrite an intervening edit observed before the atomic rename.
      if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
          || !Files.readString(file).equals(original)) {
        throw new IOException("Source changed during replacement: " + file);
      }
      Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temp);
    }
  }
}
