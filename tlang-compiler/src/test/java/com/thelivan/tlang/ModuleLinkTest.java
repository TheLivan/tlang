package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E102_UNKNOWN_MODULE;
import static com.thelivan.tlang.diag.ErrorCode.E103_PRIVATE_SYMBOL;
import static com.thelivan.tlang.diag.ErrorCode.E203_WRONG_ARITY;
import static com.thelivan.tlang.diag.ErrorCode.E210_NOT_HASHABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.thelivan.tlang.diag.Diagnostic;
import com.thelivan.tlang.diag.ErrorCode;
import com.thelivan.tlang.diag.Span;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ModuleLinkTest {
  @TempDir Path root;

  private void source(String module, String body) throws IOException {
    Path file = root.resolve(module.replace('.', '/') + ".tl");
    Files.createDirectories(file.getParent());
    Files.writeString(file, "module " + module + "\n" + body + "\n");
  }

  private void error(ErrorCode code, Span span) throws IOException {
    var diagnostics = Tlang.check(root);
    assertEquals(1, diagnostics.size(), diagnostics.toString());
    assertEquals(code, diagnostics.getFirst().code());
    assertEquals(span, diagnostics.getFirst().span());
  }

  @Test
  void checksArityBeforeTraversingMapKeys() throws IOException {
    source("lib.model", "pub record Key { value: Option }");
    source("app.main", "import lib.model\nfn check(_m: Map[model.Key, Int]) {}");
    error(E203_WRONG_ARITY, new Span(2, 25, 2, 31));
  }

  @Test
  void checksArityBeforeMatchingAnImportedResult() throws IOException {
    source("lib.result", "pub fn broken() -> Result { 1 }");
    source(
        "app.main", "import lib.result\nfn unwrap() -> Int { match result.broken() { _ -> 1 } }");
    error(E203_WRONG_ARITY, new Span(2, 20, 2, 26));
  }

  @ParameterizedTest
  @ValueSource(strings = {"app.main", "zz.main"})
  void rejectsTransitiveFloatKeysRegardlessOfFileOrder(String module) throws IOException {
    source("lib.base", "pub record Leaf { weight: Float }");
    source("lib.mid", "import lib.base\npub record Wrapped { leaf: base.Leaf }");
    source(module, "import lib.mid\npub fn check(_m: Map[mid.Wrapped, Int]) -> Int { 1 }");
    error(E210_NOT_HASHABLE, new Span(3, 26, 3, 33));
  }

  @Test
  void reportsPrivateTypesEscapingPublicSignaturesWithE103() throws IOException {
    source(
        "demo",
        """
        record Hidden { x: Int }
        enum HiddenKind { Only }
        record Internal { hidden: Hidden }
        pub record Exposed { hidden: Hidden }
        pub enum Choice {
          Plain
          Secret(value: Hidden)
        }
        pub fn params(a: Hidden, b: List[Hidden]) -> Int { 1 }
        pub fn results() -> HiddenKind { HiddenKind.Only }
        pub let CONST: HiddenKind = HiddenKind.Only
        pub fn nested(xs: List[Option[Hidden]]) -> Map[Str, List[Hidden]] { #{} }
        """);

    var diagnostics = Tlang.check(root);
    assertEquals(8, diagnostics.size(), diagnostics.toString());
    assertTrue(diagnostics.stream().allMatch(d -> d.code() == E103_PRIVATE_SYMBOL));
    assertEquals(
        List.of(
            new Span(5, 30, 5, 36),
            new Span(8, 17, 8, 23),
            new Span(10, 18, 10, 24),
            new Span(10, 34, 10, 40),
            new Span(11, 21, 11, 31),
            new Span(12, 16, 12, 26),
            new Span(13, 31, 13, 37),
            new Span(13, 58, 13, 64)),
        diagnostics.stream().map(Diagnostic::span).toList());
  }

  @Test
  void allowsPrivateTypesInPrivateDeclarationsAndBodies() throws IOException {
    source(
        "lib.util",
        """
        record Hidden { x: Int }
        enum Mode { On(value: Hidden) }
        let secret: Hidden = Hidden { x: 1 }
        fn helper(mode: Mode) -> Int { match mode { Mode.On(other) -> other.x } }
        pub fn count() -> Int {
          let item: Hidden = secret
          helper(Mode.On(item))
        }
        """);
    source("app.main", "import lib.util\npub fn run() -> Int { util.count() }");
    assertEquals(List.of(), Tlang.check(root));
  }

  @Test
  void rejectsDefaultPackageImportsFromNamedPackages() throws IOException {
    source("util", "pub fn value() -> Int { 1 }");
    source("app.main", "import util\npub fn run() -> Int { util.value() }");
    error(E102_UNKNOWN_MODULE, new Span(2, 8, 2, 12));
  }
}
