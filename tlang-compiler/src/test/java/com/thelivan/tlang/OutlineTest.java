package com.thelivan.tlang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.SourceModule;
import com.thelivan.tlang.diag.DiagnosticBag;
import com.thelivan.tlang.parser.Parser;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutlineTest {
  @Test
  void normalModePreservesDeclarationsAndDropsBodiesAndInitializers() {
    String source =
        """
        module demo

        pub record Account {
          id: Str
          balance: Int
        }

        enum Discount {
          None
          Percent(value: Int)
          Fixed {
            amount: Int
            label: Str
          }
        }

        pub let CACHE: Map[
          Str,
          List[tax.Item],
        ] = // default = empty
          #{}

        let RATE: Int /* default = 5 */ = 5

        pub io fn transfer(
          from: Str,
          to: Str,
          amount: Int,
        ) -> Result[Int, Str]
          requires amount > 0
          ensures match result {
            Ok(v) -> v >= 0
            Err(_) -> true
          }
        {
          io.println("sending")
          Ok(amount)
        }

        fn ping() {
          let x = 1
          assert x == 1
        }
        """;

    var signatures = signatures(source, false);
    assertEquals(
        List.of(
            """
            pub record Account {
              id: Str
              balance: Int
            }""",
            """
            enum Discount {
              None
              Percent(value: Int)
              Fixed {
                amount: Int
                label: Str
              }
            }""",
            """
            pub let CACHE: Map[
              Str,
              List[tax.Item],
            ]""",
            "let RATE: Int /* default = 5 */",
            """
            pub io fn transfer(
              from: Str,
              to: Str,
              amount: Int,
            ) -> Result[Int, Str]
              requires amount > 0
              ensures match result {
                Ok(v) -> v >= 0
                Err(_) -> true
              }""",
            "fn ping()"),
        signatures);
  }

  @Test
  void compactModeBuildsCanonicalOneLineSignaturesFromAst() {
    String source =
        """
        module demo

        record Empty {}

        pub record Box {
          items: List[tax.Item]
          labels: Map[Str, Option[Int]]
        }

        pub enum Discount {
          None
          Percent(value: Int)
          Fixed {
            amount: Int
            label: Str
          }
        }

        pub let CACHE: Map[
          Str,
          List[tax.Item],
        ] = #{}

        let LIMIT: Int = 10

        pub io fn run(
          items: List[tax.Item],
        )
          requires list.len(items) > 0
        {
          io.println("ok")
        }

        fn add(a: Int, b: Int) -> Int
          requires a >= 0
          requires b >= 0
          ensures result == a + b
        {
          a + b
        }
        """;

    var signatures = signatures(source, true);
    assertEquals(
        List.of(
            "record Empty {}",
            "pub record Box { items: List[tax.Item], labels: Map[Str, Option[Int]] }",
            "pub enum Discount { None | Percent(value: Int) | Fixed(amount: Int, label: Str) }",
            "pub let CACHE: Map[Str, List[tax.Item]]",
            "let LIMIT: Int",
            "pub io fn run(items: List[tax.Item]) -> Unit requires list.len(items) > 0",
            "fn add(a: Int, b: Int) -> Int requires a >= 0 requires b >= 0 ensures result == a + b"),
        signatures);
  }

  @Test
  void compactContractsPreserveStringsAndStripCommentsSafely() {
    String source =
        """
        module demo

        pub fn validate(name: Str, ok: Bool, n: Int) -> Option[Str]
          requires (
            name != "a   // not comment   /* nope */   \\"  \\\\" // keep spaces
            && name != "\\${  literal   spaces  }"
          )
          ensures match result {
            /* outer /* nested */ comment */
            Some(v) -> v/*sep*/!= "pre  ${
              // inner comment
              if ok {
                "in  ${n + 1}  end"
              } else {
                "no  "
              }
            }  post" // trailing comment
            None -> true
          }
        {
          Some(name)
        }
        """;

    var signatures = signatures(source, true);
    assertEquals(1, signatures.size());
    String signature = signatures.getFirst();
    assertFalse(signature.contains("\n"));
    assertEquals(
        "pub fn validate(name: Str, ok: Bool, n: Int) -> Option[Str]"
            + " requires ( name != \"a   // not comment   /* nope */   \\\"  \\\\\""
            + " && name != \"\\${  literal   spaces  }\" )"
            + " ensures match result { Some(v) -> v != \"pre  ${if ok {"
            + " \"in  ${n + 1}  end\" } else { \"no  \" }}  post\" | None -> true }",
        signature);
  }

  private static List<String> signatures(String source, boolean compact) {
    var bag = new DiagnosticBag();
    SourceModule module = Parser.parseModule("demo.tl", source, bag);
    assertFalse(bag.hasErrors(), bag.diagnostics().toString());
    var problems = new Problems("demo.tl", source, bag);
    return module.declarations().stream()
        .map((Declaration declaration) -> Outline.signature(declaration, problems, compact))
        .toList();
  }
}
