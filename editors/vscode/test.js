"use strict";

const assert = require("node:assert/strict");
const { execFileSync } = require("node:child_process");
const fs = require("node:fs");
const path = require("node:path");

// shortcut: loads vscode-textmate from local VS Code install (macOS default, or VSCODE_APP), add npm devDeps if running grammar tests in CI
const VSCODE_APP = process.env.VSCODE_APP || "/Applications/Visual Studio Code.app";
const CODE_BIN = path.join(VSCODE_APP, "Contents/MacOS/Code");
const APP_DIR = path.join(VSCODE_APP, "Contents/Resources/app");

// Re-exec under VS Code's Electron runtime so Node can load vscode-textmate from node_modules.asar.
if (!process.versions.electron && fs.existsSync(CODE_BIN)) {
  execFileSync(CODE_BIN, [__filename], {
    env: { ...process.env, ELECTRON_RUN_AS_NODE: "1" },
    stdio: "inherit",
  });
  process.exit(0);
}

const vsctm = require(path.join(APP_DIR, "node_modules.asar/vscode-textmate"));
const oniguruma = require(path.join(APP_DIR, "node_modules.asar/vscode-oniguruma"));

const extDir = __dirname;
const pkg = JSON.parse(fs.readFileSync(path.join(extDir, "package.json"), "utf8"));
const langConfigPath = path.join(extDir, pkg.contributes.languages[0].configuration);
const grammarPath = path.join(extDir, pkg.contributes.grammars[0].path);

// Validate language-configuration.json regexes compile in JS RegExp.
const langConfig = JSON.parse(fs.readFileSync(langConfigPath, "utf8"));
new RegExp(langConfig.indentationRules.increaseIndentPattern);
new RegExp(langConfig.indentationRules.decreaseIndentPattern);

async function loadGrammar() {
  const wasm = fs.readFileSync(
    path.join(APP_DIR, "node_modules.asar.unpacked/vscode-oniguruma/release/onig.wasm"),
  ).buffer;
  await oniguruma.loadWASM(wasm);
  const raw = fs.readFileSync(grammarPath, "utf8");
  const registry = new vsctm.Registry({
    onigLib: Promise.resolve({
      createOnigScanner: (patterns) => new oniguruma.OnigScanner(patterns),
      createOnigString: (s) => new oniguruma.OnigString(s),
    }),
    loadGrammar: async (scopeName) =>
      scopeName === "source.tlang" ? vsctm.parseRawGrammar(raw, grammarPath) : null,
  });
  return registry.loadGrammar("source.tlang");
}

function tokenize(grammar, text) {
  let state = vsctm.INITIAL;
  return text.split("\n").map((line, index) => {
    const res = grammar.tokenizeLine(line, state);
    state = res.ruleStack;
    const tokens = res.tokens.map((t) => ({
      text: line.slice(t.startIndex, t.endIndex),
      scopes: t.scopes,
    }));
    return { line: index + 1, tokens };
  });
}

function expectScope(lines, lineNo, tokenText, expectedScope, occurrence = 0) {
  const entry = lines[lineNo - 1];
  assert.ok(entry, `Line ${lineNo} out of range`);
  const matches = entry.tokens.filter((t) => t.text === tokenText);
  const tok = matches[occurrence];
  assert.ok(
    tok,
    `Token ${JSON.stringify(tokenText)} (#${occurrence}) not found on line ${lineNo}: ${JSON.stringify(entry.tokens)}`,
  );
  assert.ok(
    tok.scopes.some((s) => s === expectedScope || s.startsWith(expectedScope + ".")),
    `Expected ${JSON.stringify(tokenText)} on line ${lineNo} to have scope ${expectedScope}, got ${JSON.stringify(tok.scopes)}`,
  );
}

function expectNoScope(lines, lineNo, tokenText, forbiddenScope, occurrence = 0) {
  const entry = lines[lineNo - 1];
  const tok = entry.tokens.filter((t) => t.text === tokenText)[occurrence];
  assert.ok(tok, `Token ${JSON.stringify(tokenText)} (#${occurrence}) not found on line ${lineNo}`);
  assert.ok(
    !tok.scopes.some((s) => s === forbiddenScope || s.startsWith(forbiddenScope + ".")),
    `Did not expect ${JSON.stringify(tokenText)} on line ${lineNo} to have scope ${forbiddenScope}, got ${JSON.stringify(tok.scopes)}`,
  );
}

async function main() {
  const grammar = await loadGrammar();

  // 1. wallet.ledger from README.ru.md / TZ.md DoD
  const walletLedger = [
    "module wallet.ledger",
    "",
    "import std.map",
    "",
    "pub record Account { id: Str, balance: Int, frozen: Bool }",
    "",
    "pub enum TransferErr {",
    "  AccountNotFound(id: Str)",
    "  InsufficientFunds { available: Int, requested: Int }",
    "}",
    "",
    "pub fn transfer(",
    "  ledger: Map[Str, Account],",
    "  fromId: Str, toId: Str, amount: Int",
    ") -> Result[Map[Str, Account], TransferErr]",
    "  requires amount > 0 && fromId != toId",
    "  ensures match result {",
    "    Ok(next) -> totalBalance(next) == totalBalance(ledger)",
    "    Err(_) -> true",
    "  }",
    "{",
    "  let sender = requireActive(ledger, fromId)?",
    "  let nextLedger = ledger",
    "    |> map.put(fromId, sender with { balance: sender.balance - amount })",
    "  Ok(nextLedger)",
    "}",
  ].join("\n");
  const w = tokenize(grammar, walletLedger);
  expectScope(w, 1, "module", "keyword.control.module.tlang");
  expectScope(w, 1, "wallet", "entity.name.namespace.tlang");
  expectScope(w, 1, "ledger", "entity.name.namespace.tlang");
  expectScope(w, 3, "import", "keyword.control.import.tlang");
  expectScope(w, 3, "std", "entity.name.namespace.tlang");
  expectScope(w, 3, "map", "entity.name.namespace.tlang");
  expectScope(w, 5, "pub", "storage.modifier.visibility.pub.tlang");
  expectScope(w, 5, "record", "storage.type.record.tlang");
  expectScope(w, 5, "Account", "entity.name.type.record.tlang");
  expectScope(w, 5, "Str", "support.type.builtin.tlang");
  expectScope(w, 5, "Int", "support.type.builtin.tlang");
  expectScope(w, 5, "Bool", "support.type.builtin.tlang");
  expectScope(w, 7, "enum", "storage.type.enum.tlang");
  expectScope(w, 7, "TransferErr", "entity.name.type.enum.tlang");
  expectScope(w, 8, "AccountNotFound", "entity.name.type.tlang");
  expectScope(w, 12, "fn", "storage.type.function.tlang");
  expectScope(w, 12, "transfer", "entity.name.function.tlang");
  expectScope(w, 15, "->", "keyword.operator.arrow.tlang");
  expectScope(w, 15, "Result", "support.type.builtin.tlang");
  expectScope(w, 15, "Map", "support.type.builtin.tlang");
  expectScope(w, 15, "Account", "entity.name.type.tlang");
  expectScope(w, 15, "TransferErr", "entity.name.type.tlang");
  expectScope(w, 16, "requires", "keyword.control.contract.requires.tlang");
  expectScope(w, 17, "ensures", "keyword.control.contract.ensures.tlang");
  expectScope(w, 17, "match", "keyword.control.match.tlang");
  expectScope(w, 18, "Ok", "support.class.builtin.tlang");
  expectScope(w, 18, "totalBalance", "entity.name.function.call.tlang");
  expectScope(w, 19, "Err", "support.class.builtin.tlang");
  expectScope(w, 19, "_", "variable.language.wildcard.tlang");
  expectScope(w, 19, "true", "constant.language.boolean.true.tlang");
  expectScope(w, 22, "let", "storage.type.let.tlang");
  expectScope(w, 22, "requireActive", "entity.name.function.call.tlang");
  expectScope(w, 22, "?", "keyword.operator.try.tlang");
  expectScope(w, 24, "|>", "keyword.operator.pipe.tlang");
  expectScope(w, 24, "put", "entity.name.function.call.tlang");
  expectScope(w, 24, "with", "keyword.operator.wordlike.with.tlang");
  expectScope(w, 24, "balance", "variable.other.property.tlang", 1);

  // 2. io vs std.io vs io.println, var vs let, contracts/tests, Discount.None, numbers, lambdas
  const features = [
    "import std.io",
    "io fn main(cb: IoFn(Str) -> Unit) {",
    "  var count = 1_000",
    "  let rate = 3.14",
    "  let d = Discount.None",
    "  let _ = todo()",
    "  let f = fn(x) { panic(\"boom\") }",
    "  io.println(\"done\")",
    "}",
    "io test \"runs io\" {",
    "  assert true",
    "}",
  ].join("\n");
  const f = tokenize(grammar, features);
  expectScope(f, 1, "io", "entity.name.namespace.tlang");
  expectNoScope(f, 1, "io", "storage.modifier.effect.io.tlang");
  expectScope(f, 2, "io", "storage.modifier.effect.io.tlang");
  expectScope(f, 2, "fn", "storage.type.function.tlang");
  expectScope(f, 2, "main", "entity.name.function.tlang");
  expectScope(f, 2, "IoFn", "support.type.builtin.io.tlang");
  expectScope(f, 3, "var", "storage.type.mutable.var.tlang");
  expectScope(f, 3, "1_000", "constant.numeric.integer.tlang");
  expectScope(f, 4, "let", "storage.type.let.tlang");
  expectScope(f, 4, "3.14", "constant.numeric.float.tlang");
  expectScope(f, 5, "None", "entity.name.type.tlang");
  expectNoScope(f, 5, "None", "support.class.builtin.tlang");
  expectScope(f, 6, "todo", "support.function.builtin.tlang");
  expectScope(f, 7, "fn", "storage.type.function.tlang");
  expectScope(f, 7, "panic", "support.function.builtin.tlang");
  expectScope(f, 8, "io", "variable.other.tlang");
  expectNoScope(f, 8, "io", "storage.modifier.effect.io.tlang");
  expectScope(f, 8, "println", "entity.name.function.call.tlang");
  expectScope(f, 10, "io", "storage.modifier.effect.io.tlang");
  expectScope(f, 10, "test", "keyword.control.contract.test.tlang");
  expectScope(f, 11, "assert", "keyword.control.contract.assert.tlang");

  // 3. Nested /* /* */ */ block comments (single-line and multi-line)
  const comments = [
    "/* outer /* inner */ still comment */ let ok = 1",
    "/* line1",
    "   /* nested",
    "   */ still commented",
    "*/ let after = 2 // trailing /* not block",
    "let live = 3",
  ].join("\n");
  const c = tokenize(grammar, comments);
  expectScope(c, 1, " still comment ", "comment.block.tlang");
  expectScope(c, 1, "let", "storage.type.let.tlang");
  expectNoScope(c, 1, "let", "comment.block.tlang");
  expectScope(c, 4, " still commented", "comment.block.tlang");
  expectScope(c, 5, "let", "storage.type.let.tlang");
  expectNoScope(c, 5, "let", "comment.block.tlang");
  expectScope(c, 6, "let", "storage.type.let.tlang");
  expectNoScope(c, 6, "let", "comment.block.tlang");

  // 4. Nested string interpolation, braces/maps inside ${...}, escapes, unterminated strings, semicolons
  const strings = [
    'let a = "outer ${"inner ${x}"} tail"',
    'let b = "rec ${Account { id: "a}b", balance: 1 }} end"',
    'let c = "map ${#{ "k": 1 }} end"',
    'let d = "esc \\${nope} \\\\${yes} \\n \\q"',
    'let e = "multi ${1 +',
    '  2} end"',
    'let bad = "unterminated',
    "let recovered = 1;",
  ].join("\n");
  const s = tokenize(grammar, strings);
  expectScope(s, 1, "x", "variable.other.tlang");
  expectScope(s, 1, " tail", "string.quoted.double.tlang");
  expectNoScope(s, 1, " tail", "meta.template.expression.tlang");
  expectScope(s, 2, "Account", "entity.name.type.tlang");
  expectScope(s, 2, " end", "string.quoted.double.tlang");
  expectNoScope(s, 2, " end", "meta.template.expression.tlang");
  expectScope(s, 3, "#{", "punctuation.section.map.begin.tlang");
  expectScope(s, 3, " end", "string.quoted.double.tlang");
  expectNoScope(s, 3, " end", "meta.template.expression.tlang");
  expectScope(s, 4, "\\$", "constant.character.escape.tlang");
  expectScope(s, 4, "{nope} ", "string.quoted.double.tlang");
  expectScope(s, 4, "\\\\", "constant.character.escape.tlang");
  expectScope(s, 4, "yes", "variable.other.tlang");
  expectScope(s, 4, "\\n", "constant.character.escape.tlang");
  expectScope(s, 4, "\\q", "invalid.illegal.escape.tlang");
  expectScope(s, 6, "2", "constant.numeric.integer.tlang");
  expectScope(s, 6, " end", "string.quoted.double.tlang");
  expectScope(s, 8, "let", "storage.type.let.tlang");
  expectNoScope(s, 8, "let", "string.quoted.double.tlang");
  expectScope(s, 8, ";", "invalid.illegal.semicolon.tlang");

  // 5. Real repository .tl files tokenize cleanly without stuck comment/string states
  const repoRoot = path.resolve(extDir, "../..");
  for (const rel of [
    "examples/quantity.tl",
    "tlang-cli/src/demo/billing/pricing.tl",
    "benchmarks/pilot/solutions/gemini/tlang/cache.tl",
  ]) {
    const src = fs.readFileSync(path.join(repoRoot, rel), "utf8");
    let state = vsctm.INITIAL;
    for (const line of src.split("\n")) {
      state = grammar.tokenizeLine(line, state).ruleStack;
    }
    assert.equal(state.depth, 1, `${rel} ended with unclosed TextMate rule stack (depth=${state.depth})`);
    const probe = grammar.tokenizeLine("let end_check = 1", state).tokens[0];
    assert.deepEqual(
      probe.scopes,
      ["source.tlang", "storage.type.let.tlang"],
      `${rel} leaked scopes after EOF: ${JSON.stringify(probe.scopes)}`,
    );
  }

  console.log("OK: tlang TextMate grammar verified against vscode-textmate");
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
