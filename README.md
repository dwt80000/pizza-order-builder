# Pizza order builder

A command-line **order builder** and a separate Spring Boot **order service** that talk over HTTP.
You need JDK 21 or later. The Maven wrapper downloads the rest.

| Module | Contents |
|---|---|
| `core` | Menu, order, pricing and promo rules. Plain Java, used by both programs |
| `service` | The order service: Spring Boot, `JdbcClient`, H2 in a file |
| `builder` | The order builder |

## Run it

From the root of the repository (on Windows, use `mvnw.cmd`):

```sh
./mvnw package                                       # build and run all tests
java -jar service/target/service-1.0.0-app.jar       # terminal 1: service on 127.0.0.1:8080
java -jar builder/target/builder-1.0.0-app.jar       # terminal 2: order builder
```

`./mvnw test` runs only the tests. If port 8080 is taken, start the service with `--server.port=9090`
and give the builder the address: `java -jar builder/target/builder-1.0.0-app.jar http://127.0.0.1:9090`.

In the builder, try:

```
add 2 large bacon, extra cheese
tip 15%
promo SAVE5
describe
submit
```

The total is printed again after every change. `help` lists all commands.

**Playing the restaurant.** Status is advanced by hand:

```sh
curl localhost:8080/kitchen/orders                   # find the order ID
curl -X POST localhost:8080/kitchen/orders/ORDER_ID/status \
  -H 'Content-Type: application/json' -d '{"status": "STARTED"}'
```

Then `READY_FOR_PICKUP`, then `DELIVERED`.

**Seeing a lost reply and a retry.** Start the service with `--pizza.drop-responses=3`. It saves the
first three writes but answers 504. In the builder, `submit` reports no answer, because the client
has already tried three times. `submit` again returns the order, and the kitchen list has only one.

Orders are kept in `./data`; delete that directory to start fresh.

## API

JSON over HTTP. Money is always a whole number of cents.

| Request | Purpose |
|---|---|
| `GET /menu` | Prices, rates and promo codes; the builder loads them at startup |
| `POST /orders` | Place an order. Requires an `Idempotency-Key` header |
| `GET /orders/{id}` | Status, contents and price |
| `PUT /orders/{id}` | Replace the contents, only while Not Started |
| `POST /orders/{id}/cancel` | Cancel, only while Not Started |
| `GET /kitchen/orders` | Restaurant: all orders |
| `POST /kitchen/orders/{id}/status` | Restaurant: move to the named status |

```sh
curl -X POST localhost:8080/orders \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: 3f0c9a52-demo' -d '{
  "order": {
    "items": [{"size": "large", "quantity": 2, "toppings": ["bacon", "extra cheese"]}],
    "tip": {"type": "percent", "percent": "15"},
    "promoCodes": ["SAVE5"]
  },
  "expectedTotalCents": 2885
}'
```

```
{"id": "0b9c...", "status": "NOT_STARTED", "statusLabel": "Not Started", "version": 1,
 "order": {...}, "quote": {"subtotalCents": 2856, ..., "totalCents": 2885}}
```

A dollar tip is `{"type": "amount", "cents": 450}`. `PUT` takes the same body plus
`"expectedVersion": 1`, the `version` last seen.

`POST /orders` answers 201 for a new order and 200 for a replay. Errors are RFC 9457 problem
details, usually with a stable `code`: 400 for a malformed request, 404 for an unknown order, 422
for a broken menu rule, and 409 for a conflict with the current state (`NOT_MODIFIABLE`,
`VERSION_CONFLICT`, `PRICE_MISMATCH`, `INVALID_TRANSITION`, `IDEMPOTENCY_KEY_REUSED`).

## Assumptions

**Pricing**

1. **A line item is one kind of pizza**: a size, a quantity, and any number of different toppings, basic and premium mixed freely.
2. **Each topping is a percentage of the size's base price**, never of a price that already includes toppings. Quantity multiplies the pizza with its toppings.
3. **Order of calculation:** subtotal, then discount, then tax, then tip.
4. **Tax is charged on the discounted subtotal.** The brief calls ILOVEPIZZA a discount "before tax". The tip is not taxed.
5. **A percentage tip is a percentage of the discounted subtotal plus tax**, which is how I read "the total bill".
6. **Rounding is half up to the cent, at each amount shown** (topping, discount, tax, tip), and later steps use the rounded value. Rounding only at the end can print lines that do not add up: a $5.00 pizza with $0.33 tax and a $0.80 tip would total $6.12.

**Promo codes**

7. **"Order total before tax"** means pizzas and toppings, before any discount and without the tip.
8. **"Over $20" is strict:** exactly $20.00 does not qualify for SAVE5.
9. **SAVE5 is refused, with the reason, on an order that does not qualify.** If a later change takes the order to $20 or less, the code is removed and the customer is told. It does not come back by itself; the customer enters it again.
10. **A conflicting code is refused and the first one stays.** The message says which to remove. The program does not pick the better deal.
11. **Each code can be used once per order**, and codes ignore case. There is no limit per customer, because customers are anonymous.

**Input**

12. **A topping can be on a pizza once.** The brief gives no price for a double topping. "Extra cheese" is an ordinary topping.
13. **Limits against typing mistakes:** quantity 1 to 100, 50 lines per order, tip up to $1,000 or 100%. More than two decimals is refused, not rounded.
14. **`tip 5` means $5; `tip 5%` means a percentage.** The default is no tip.
15. **An empty order cannot be sent.**

**Lifecycle**

16. **Cancelled is a fifth status.** The order is kept, so it can still be looked up and a repeated cancel succeeds.
17. **Status moves one step forward at a time.** Only the customer can cancel; the restaurant cannot.
18. **An update replaces the whole order**, including tip and promo codes, at current menu prices.
19. **A placed order keeps the price agreed when it was sent**, whatever happens to the menu later.
20. **Anyone with the order ID can view and change the order**, as there are no accounts. IDs are therefore random. The kitchen endpoints are unprotected, since auth is out of scope.

## Design

### Data model

`Menu` holds prices and promo rules. An `Order` is a list of `LineItem`s plus a tip and promo codes,
and carries no prices. A `Quote` is the result of pricing an order against a menu. `PlacedOrder` is
what the service stores: the order, the agreed quote, a version and an `OrderStatus`.

### Money and pricing

Money is a `long` number of cents and rates are `BigDecimal`. No price uses `float` or `double`: tax
on $19.00 is exactly $1.235, which rounds to $1.24, but computed in `float` it came out as $1.23.

`Pricing.quote` in `core` is the only code that calculates a total, and it runs in **both**
programs. The builder needs it for a running total that works on a poor connection. The service
needs it because a client's price cannot be trusted. Sharing code does not guarantee agreement,
since the builder's prices may be out of date, so every submit and update carries the total the
customer saw. If the service's result differs, it stores nothing and answers `PRICE_MISMATCH`. The
builder then reloads the prices, and the customer can see the new total before sending again. **No
order is stored at a total other than the one the builder was showing.**

The cost is that a client in another language could not share this module. It would need a
`POST /quotes` endpoint, or its own implementation protected by the same check.

### Extending the menu

*What* we sell is in enums (`Size`, `Topping`, `ToppingCategory`), so a misspelled topping does not
compile. *What it costs* is in `menu.json`.

| To add | Change |
|---|---|
| A topping | One line in `Topping`, naming its category |
| A size or category | One enum line, and its price or rate in `menu.json` |
| A promo code | An entry in `menu.json` |

`Pricing` does not change for any of these. A size or category without a price stops the service at
startup. The trade-offs are that a new topping needs a rebuild and restart, and that
a size or topping that has been ordered cannot be deleted, because stored orders refer to it by name.

Promo codes go through a small rule engine. A rule is a list of *conditions*, an *effect* and a list
of *conflicts*:

```json
"PARTY20": {
  "conditions": [{"type": "subtotalOver", "cents": 5000}],
  "effect": {"type": "percentOff", "rate": "0.20"},
  "conflictsWith": ["SAVE5"]
}
```

A conflict declared by one rule applies in both directions, so SAVE5 needs no edit. A new *kind* of
condition, such as "at least three pizzas", is one class implementing `Condition`, registered in that
interface's annotation. The engine and `Pricing` stay the same. I did not use a rule engine library:
two promo codes do not justify one.

### Order lifecycle

```
Not Started ──> Started ──> Ready for Pickup ──> Delivered
     └────────> Cancelled
```

The allowed moves are in `OrderStatus`. Every change is a single SQL `UPDATE` that carries its own
precondition, and the number of rows changed says whether it won:

```sql
UPDATE orders SET status = :target WHERE id = :id AND status IN (:sources)
```

**Retrying a submission after a timeout.** The builder creates a random key for the submission and
sends the same key and body on every attempt. The service stores the key with the order, in a column
with a unique constraint. If the first attempt was saved and only the reply was lost, the retry
returns that order. If it never arrived, the retry creates it. If both arrive together, the
constraint lets one in and the other returns the same order. The key is looked up before validation,
so a retry works even after a restart or a price change.

The less obvious risk is a customer who times out, *edits* the order and submits again, which could
create two orders. The builder refuses edits until the unanswered submit is resolved.

*Guarantee: at most one order per key.* The key lives in the builder's memory, so this does not
cover closing the builder before an answer arrives.

**Cancelling as the kitchen starts.** The database locks the row, so one `UPDATE` goes first and the
other finds the status already changed. If cancel wins, the kitchen gets `INVALID_TRANSITION` and
must not cook. If the kitchen wins, the customer is told the order is Started and can no longer be
cancelled. *Guarantee: exactly one succeeds, and the other side is told.* The database enforces
this, so it does not depend on running a single instance of the service.

**Other retries.** Repeating a cancel or a status change that already happened succeeds without
further effect. The kitchen names the status it wants instead of saying "next", so a retry cannot
skip a stage. An update carries the version it was based on, so an old update that arrives late, or
one from a second device, cannot silently overwrite a newer one.

### Libraries

`JdbcClient` instead of JPA, because the guarantees above rest on two conditional `UPDATE`s that are
easier to check when written out. H2 in a file, because it needs no setup and orders survive a restart.
It runs with `WRITE_DELAY=0`: by default H2 can confirm an order up to 500 ms before writing it to the
file, and killing the service in that window lost the order.

### Cut or faked, and what comes next

I put the effort into pricing and into what happens when a request is lost, late or repeated, because
mistakes there cost the customer money. Breadth and appearance came second.

- **Faked:** the kitchen, which is a `curl` command.
- **Cut:** saving the unsent draft and pending key to disk. This closes the gap above and is what I would build first.
- **Cut:** changing the menu without a restart. I would move it to the service's database.
- **Cut:** a graphical interface. `Session` holds the builder's behavior and knows nothing about the console, so one can be added on top.
- **Cut:** push notifications (`status` is on request), expiry of old keys, database migrations, paging of the kitchen list, and Docker.
- **Next:** `POST /quotes`, for clients that cannot share the Java pricing code.

## Tests

| Invariant | Why it was chosen | Where |
|---|---|---|
| Amounts match hand calculations, and printed lines add up to the total | Errors here cost someone money | `PricingTest` |
| Promo threshold, conflicts in both directions, a new promo by data alone | Boundary cases, and the extensibility claim | `PricingTest` |
| Simultaneous submits with one key make one order | Duplicates are the likeliest harm from bad connections | `OrderServiceTest` |
| Cancel or update against start: a clear winner, over 200 real races each | Check-then-write code would pass any sequential test | `OrderServiceTest` |
| Every pair of statuses is allowed or refused as designed | Covers the moves nobody thinks to try | `OrderServiceTest` |
| The total shown is the total stored, or nothing is stored | An explicit requirement, easy to break with old prices | `EndToEndTest` |
| Lost replies and timeouts never lead to a second order | The real builder and service, over HTTP | `EndToEndTest`, `SessionTest` |

The race tests call the service directly, because a client that retries would hide errors.

**Not covered:** the prompt loop in `BuilderApplication` (run by hand only), the H2 file
(the tests use H2 in memory; that orders survive `kill -9` was checked by hand), and sustained load.

## AI usage

I used Claude Code to draft the code, tests and this README, and had it walk me through each module.

**Output I rejected or changed:** I had the first draft, in Python, rebuilt in Java and Spring Boot,
which I know better. I changed SAVE5 from a code that stayed on the order, inactive, until it passed
$20 to one that is refused at once with a reason. I also asked for enums instead of strings for sizes
and toppings, a general rule engine for promos, and repeated code reviews. They found bugs the
tests had missed, including two crashes and a way to end up with two orders.

**My own ideas that I dropped:** `float` for money, and rounding only at the end. Checked against
thousands of generated orders, the first got some taxes wrong by a cent and the second printed lines
that did not add up. A separate server to push menu changes was too much for this exercise.

**What I verified myself, and how:** That a retry never creates a second order. I started the service
with `--pizza.drop-responses=3`, so it saved the order but its replies were lost. My first `submit`
got no answer, the second returned an order ID, and `GET /kitchen/orders` listed exactly one order,
with that ID. I also priced an order by hand from the rules in the brief: one medium
pizza with garlic and onions and a $2 tip. 7 + 0.77 + 0.56 = $8.33, plus 6.5% tax and the tip, is
$10.87, and the program shows the same total. Finally, I read the test cases and ran the suite;
every test passed.
