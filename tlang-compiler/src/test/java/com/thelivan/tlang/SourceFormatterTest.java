package com.thelivan.tlang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class SourceFormatterTest {
  @TempDir Path root;

  private void formats(String input, String expected) throws IOException {
    Path file = Files.writeString(root.resolve("demo.tl"), input);
    var result = SourceFormatter.format(file, false);
    assertEquals(List.of(), result.diagnostics());
    assertEquals(List.of(file), result.changed());
    assertEquals(expected, Files.readString(file));
    assertEquals(
        new SourceFormatter.Result(List.of(), List.of()), SourceFormatter.format(file, true));
  }

  @Test
  void formatsContractsTypesAndInterleavedTestsWithoutResolvingNames() throws IOException {
    formats(
        """
        module demo
        import domain . {Amount,unit}
        import std . io
        // Amounts
        pub record Order{amount:Amount,units: List [ Int ]}
        io test "unit"{ io.println( unit() ) }
        pub fn cost(x:Order)->Option [Int] requires x.amount>0
        ensures match result{Some(n)->n>=0
        None->true}
        {let n=get(x)?
        Some(n*2)}
        """,
        """
        module demo

        import domain.{Amount, unit}
        import std.io

        // Amounts
        pub record Order { amount: Amount, units: List[Int] }

        io test "unit" {
          io.println(unit())
        }

        pub fn cost(x: Order) -> Option[Int]
          requires x.amount > 0
          ensures match result {
            Some(n) -> n >= 0
            None -> true
          }
        {
          let n = get(x)?
          Some(n * 2)
        }
        """);
  }

  @Test
  void preservesLiteralAndCommentTextIncludingNestedInterpolationsAndCrLf() throws IOException {
    formats(
        """
        // hello 🌍
        module demo // heading
        fn f(){/* outer /* nested */
         end */ let x="a  // \\$ ${"/*${ 1+2 }*/"} 🐾" // last
        assert x!="", "ok" }
        """
            .replace("\n", "\r\n"),
        """
        // hello 🌍
        module demo // heading

        fn f() {
          /* outer /* nested */
         end */ let x = "a  // \\$ ${"/*${1 + 2}*/"} 🐾" // last
          assert x != "", "ok"
        }
        """
            .replace("\n", "\r\n"));
  }

  @Test
  void separatesUnaryAndBinaryMinusAndKeepsStatementBoundaries() throws IOException {
    formats(
        """
        module demo
        fn f(){let x=1-
        - 2
        return
        - 3
        ( x)
        x/* split
        */- 4
        if !false{ -x }else{0}
        [1,
        2,3,]
        |>list.sum( )}
        """,
        """
        module demo

        fn f() {
          let x = 1 -
            -2
          return
          -3
          (x)
          x /* split
        */ -4
          if !false { -x } else { 0 }
          [
            1,
            2, 3,
          ]
            |> list.sum()
        }
        """);
  }

  @Test
  @EnabledOnOs({OS.LINUX, OS.MAC})
  void refusesSymlinksBeforeEditingAnyFiles() throws IOException {
    Path file = Files.writeString(root.resolve("a.tl"), "module a");
    Path link = Files.createSymbolicLink(root.resolve("b.tl"), file);
    assertThrows(IOException.class, () -> SourceFormatter.format(root, false));
    assertTrue(Files.isSymbolicLink(link));
    assertEquals("module a", Files.readString(file));
  }
}
