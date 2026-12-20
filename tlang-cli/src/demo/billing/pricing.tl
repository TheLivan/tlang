module billing.pricing

import std.io

pub record Order { subtotal: Int, discount: Discount }

pub enum Discount {
  FullPrice
  Fixed(amount: Int)
}

fn amount(discount: Discount) -> Result[Int, Str] {
  match discount {
    Discount.FullPrice -> Ok(0)
    Discount.Fixed(value) -> if value >= 0 { Ok(value) } else { Err("negative discount") }
  }
}

pub fn total(order: Order) -> Result[Int, Str]
  requires order.subtotal >= 0
  ensures match result {
    Ok(value) -> value >= 0 && value <= order.subtotal
    Err(_) -> true
  }
{
  let reduction = amount(order.discount)?
  if reduction > order.subtotal { Err("discount exceeds subtotal") }
  else { Ok(order.subtotal - reduction) }
}

pub fn preview(order: Option[Order]) -> Option[Result[Int, Str]] {
  Some(total(order?))
}

pub io fn announce(message: Str) {
  io.println(message)
}
