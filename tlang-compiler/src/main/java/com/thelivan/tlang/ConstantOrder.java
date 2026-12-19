package com.thelivan.tlang;

import static com.thelivan.tlang.diag.ErrorCode.E109_CYCLIC_CONSTANT;

import com.thelivan.tlang.ast.Declaration;
import com.thelivan.tlang.ast.Declaration.Const;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Local references resolved while checking each function and initializer. */
final class ConstantOrder {
  private final Map<String, Set<String>> references = new HashMap<>();

  void reference(Declaration from, String to) {
    references.computeIfAbsent(from.name().value(), ignored -> new LinkedHashSet<>()).add(to);
  }

  // Follow calls until a constant is reached. Mutually recursive functions are legal.
  private Iterator<String> dependencies(String name, Map<String, Declaration> declarations) {
    var pending = new ArrayDeque<>(references.getOrDefault(name, Set.of()));
    var visited = new HashSet<String>();
    var dependencies = new LinkedHashSet<String>();
    while (!pending.isEmpty()) {
      String target = pending.remove();
      if (declarations.get(target) instanceof Const) {
        dependencies.add(target);
      } else if (visited.add(target)) {
        pending.addAll(references.getOrDefault(target, Set.of()));
      }
    }
    return dependencies.iterator();
  }

  List<Const> sorted(Map<String, Declaration> declarations, Problems problems) {
    var result = new ArrayList<Const>();
    var done = new HashSet<String>();
    var active = new LinkedHashSet<String>();
    var stack = new ArrayDeque<Iterator<String>>();
    stack.push(declarations.keySet().iterator());
    while (!stack.isEmpty()) {
      var next = stack.peek();
      if (!next.hasNext()) {
        stack.pop();
        if (!active.isEmpty()) {
          String name = active.removeLast();
          done.add(name);
          result.add((Const) declarations.get(name));
        }
        continue;
      }
      String name = next.next();
      if (!(declarations.get(name) instanceof Const constant) || done.contains(name)) {
        continue;
      }
      if (!active.add(name)) {
        var path = new ArrayList<>(active);
        var cycle = path.subList(path.indexOf(name), path.size());
        problems.error(
            E109_CYCLIC_CONSTANT,
            constant.name().span(),
            "Cyclic constant initialization: " + String.join(" -> ", cycle) + " -> " + name);
        continue;
      }
      stack.push(dependencies(name, declarations));
    }
    return List.copyOf(result);
  }
}
