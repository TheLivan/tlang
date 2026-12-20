package com.thelivan.tlang;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;

record SourceEdit(Path file, String original, String updated) {
  static String read(Path file) throws IOException {
    if (!Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)
        .isRegularFile()) {
      throw new IOException("Expected a regular source file: " + file);
    }
    return Files.readString(file);
  }

  void writeAtomically() throws IOException {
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
