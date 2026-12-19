module ifelse

pub fn sign(n: Int) -> Int {
  if n < 0 { -1 } else if n > 0 { 1 } else { 0 }
}

test "sign distinguishes zero from positive and negative values" {
  assert sign(-5) == -1
  assert sign(0) == 0
  assert sign(5) == 1
}
