import billing.pricing;
import billing.pricing.Discount;
import billing.pricing.Order;
import tlang.runtime.Option;
import tlang.runtime.Result;

public final class Billing {
  public static void main(String[] args) {
    var order = new Order(100, new Discount.Fixed(25));
    var total = pricing.total(order);
    assert total.equals(new Result.Ok<>(75L));
    assert pricing.total(new Order(100, new Discount.FullPrice())).equals(new Result.Ok<>(100L));
    assert pricing
        .total(new Order(100, new Discount.Fixed(-1)))
        .equals(new Result.Err<>("negative discount"));
    assert pricing
        .total(new Order(100, new Discount.Fixed(101)))
        .equals(new Result.Err<>("discount exceeds subtotal"));
    assert pricing.preview(new Option.Some<>(order)).equals(new Option.Some<>(total));
    assert pricing.preview(new Option.None<>()).equals(new Option.None<>());
    pricing.announce("Total = " + total);
  }
}
