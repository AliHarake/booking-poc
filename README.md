# Booking service (Clojure PoC)

A small, focused proof of concept for a vacation-rental booking service: properties, bookings, and
an availability check. The point of the project is one hard problem done correctly, namely
preventing double-booking of a property even under concurrent requests, and showing how I reason
about it in idiomatic Clojure.

It is deliberately small. There is no auth, no payments, no pricing, no channel sync, and no UI.
Those are noted under "Future work".

## The core idea: double-booking is prevented by the database, not by application code

The rule is simple to state: two confirmed bookings for the same property must never have
overlapping date ranges. The interesting question is where to enforce it.

The tempting approach is to check availability and then insert:

```
;; DO NOT do this
(when (available? property dates)   ; read
  (insert-booking! property dates)) ; write
```

This has a race. Two requests for the same dates can both run the check, both see "available", and
both insert. The window between the read and the write is exactly where a popular property gets
double-booked. No amount of application-level locking makes this clean, and it does not survive
multiple server instances.

So I push the guarantee into Postgres, where it cannot be raced:

```sql
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE bookings (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  property_id     uuid NOT NULL REFERENCES properties(id),
  guest_name      text NOT NULL,
  check_in        date NOT NULL,
  check_out       date NOT NULL,
  status          text NOT NULL DEFAULT 'confirmed',
  idempotency_key text UNIQUE,
  during          daterange GENERATED ALWAYS AS (daterange(check_in, check_out, '[)')) STORED,
  created_at      timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT valid_dates CHECK (check_out > check_in),
  CONSTRAINT no_overlap  EXCLUDE USING gist (property_id WITH =, during WITH &&)
                         WHERE (status = 'confirmed')
);
```

A few things worth calling out:

- `no_overlap` is the guarantee. It is a GiST exclusion constraint: for any two confirmed rows of
  the same `property_id` (`WITH =`), their `during` ranges may not overlap (`WITH &&`). The
  `btree_gist` extension is what lets one GiST index mix the equality test on `property_id` with the
  range-overlap test. The constraint is enforced at insert time inside the database, so concurrent
  inserts are serialized by it. There is no read-then-write window to lose.
- `daterange(check_in, check_out, '[)')` uses half-open bounds: check-in inclusive, check-out
  exclusive. The checkout day is free for the next guest, which is the correct hotel-night
  semantics. A guest checking out on the 5th and another checking in on the 5th do not conflict.
- The application catches the exclusion violation (SQLSTATE `23P01`) and turns it into a clean
  `409 Conflict` ("those dates are not available") rather than leaking a database error.

The concurrency test (below) is the proof that this holds under real load.

## Idempotent booking creation

`POST /bookings` accepts an optional `Idempotency-Key` header. If a booking already exists for that
key, the original booking is returned with `200` instead of creating a second one, so a retry or a
double-submit is safe. `idempotency_key` is `UNIQUE`, so the database is still the backstop: a
concurrent first-use of the same key raises a unique violation (`23505`) which I translate into the
same replay result. I look the key up before inserting as well, because a same-key, same-dates
replay would otherwise trip both the unique and the overlap constraint and Postgres does not promise
which it reports first.

One deliberate simplification: the replay matches on the key alone, so a reused key with a different
body still returns the original booking. A production implementation would hash the request body and
reject a mismatch with a 422; I kept the PoC at key-only scope.

## Functional core, imperative shell

The overlap and date logic lives in the bookings slice's `availability.clj` as pure functions over
`java.time.LocalDate` (`valid-range?`, `nights`, `overlaps?`, `availability-summary`). No I/O, no
database. That makes the interesting decisions, including the back-to-back edge case, fast and
trivial to unit test. It sits inside the bookings slice because only that slice uses it; if a second
slice ever needed the same rule, that is when it would move to a shared kernel.

The shell (each slice's `db.clj` and `handler.clj`) does the database work: it runs the insert,
translates the constraint violations into HTTP results, and calls into the pure core for the
read-side availability answer. The same overlap rule is therefore expressed in two places by design:
the pure core for the read path and clarity, and the database constraint as the authoritative
enforcement on writes.

## Validation with Malli via Reitit coercion

Request and response bodies, path params, and query params are described as Malli schemas (each
slice's `specs.clj`) and coerced by Reitit. Inbound UUID strings become UUIDs, malformed input is
rejected with a structured `400` before it reaches a handler, and responses are validated on the way
out. Because the schemas are the single source of truth, they also generate the OpenAPI/Swagger documentation (Swagger UI is served
at the server root), so the validation and the published docs cannot diverge.

## Project structure: vertical slices

The code is organized by feature, not by technical layer. Each entity is a self-contained slice that
owns its full stack (routes, handlers, data access, schemas), and a thin composition root assembles
the slices into one system. This is the layout I reach for on a real service: it keeps a feature's
concerns together and scales to dozens of entities without any file becoming a dumping ground.

```
src/booking_poc/
  main.clj              ; entry point
  system.clj            ; Integrant components (db pool, migrations, web server)
  routes.clj            ; composition root: gathers every slice's routes, applies middleware
  db.clj                ; shared kernel: datasource + query helpers
  properties/           ; the properties slice
    specs.clj           ;   Malli schemas
    db.clj              ;   data access
    handler.clj         ;   Ring handlers
    routes.clj          ;   route data
  bookings/             ; the bookings slice (owns the availability read too)
    specs.clj
    availability.clj    ;   pure date/overlap core (used only by this slice)
    db.clj              ;   queries + create-booking (conflict / idempotency handling)
    handler.clj
    routes.clj
```

A slice exposes its routes via `(routes handling)`, where `handling` (built in the composition
root) closes over the deps map (`{:db datasource}`) and adapts each `[deps request]` handler into a
plain Ring handler. `routes.clj` concatenates the slices behind
`/health` and the shared coercion and content-negotiation middleware. Cross-slice dependencies point
in the natural direction: `bookings` reads `properties` (a booking references a property), never the
reverse. Genuinely shared, stable code (the JDBC helpers in `db.clj`) lives at the top level rather
than being duplicated per slice; the pure availability core stays inside the bookings slice because
only that slice uses it.

Migrations stay centralized under `resources/migrations` because schema changes are an ordered
timeline, not per-feature state; they are split one file per entity (`...-properties`, `...-bookings`)
so each entity's schema is still easy to find.

For a two-entity sample this is arguably more structure than strictly necessary, and a simple
layer-based layout (one `handlers.clj`, one `routes.clj`) would also be fine here. I chose slices
because it is how the service would actually grow, and it makes the shape of the domain obvious from
the directory tree.

## The stack and why

- **tools.deps (`deps.edn`)** for dependencies and aliases. Standard, no Leiningen needed.
- **Ring on Undertow** (`ring-undertow-adapter`) for HTTP. Undertow is a solid, well-known server.
- **Reitit** (`reitit-ring`) for routing, with **Malli** coercion, **Muuntaja** for JSON, and
  `reitit-swagger` for the generated OpenAPI docs.
- **ring-http-response** for response helpers (`ok`, `created`, `conflict`, ...), so handlers read
  as intent rather than status-code maps, and 201s carry a proper `Location` header.
- **next.jdbc** for database access and **HoneySQL** to build SQL as data.
- **PostgreSQL** for the exclusion-constraint guarantee, which is the whole point.
- **HikariCP** for connection pooling, via `next.jdbc.connection`.
- **Migratus** for schema migrations, applied on startup.
- **Integrant** for the system lifecycle (pool, migrations, and server as components).
- **clojure.test** with the Cognitect test-runner.

A note on versions: `ring-undertow-adapter` is pinned to the release on the Undertow 2.3 line, which
targets Java 11, so the service runs on any JDK 11 or newer. On a JDK 17+ you can move to the latest
adapter (Undertow 2.4) with a one-line change in `deps.edn`. Everything else is current.

## Running it

Prerequisites: a JDK (11 or newer), the Clojure CLI, and Docker.

```bash
# 1. Start Postgres (also creates the booking_test database used by the suite).
docker compose up -d

# 2. Start the service. Migrations run automatically on startup.
clojure -M:run
# Booking service listening on port 7878
```

The server reads `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`, and `PORT` from the
environment, with local defaults that match `docker-compose.yml`.

Interactive API docs (Swagger UI) are served at `http://127.0.0.1:7878/`, backed by the OpenAPI
spec at `/swagger.json`. Both are generated from the same Malli schemas the routes use for
coercion, so the docs cannot drift from the validation.

For REPL-driven development, `clojure -M:dev:nrepl` starts a headless nREPL server and writes a
`.nrepl-port` file for the editor to connect to; once connected, `(start)`, `(restart)`, and
`(stop)` control the running system.

### Trying the API with curl

```bash
BASE=http://127.0.0.1:7878

# Health
curl -s $BASE/health
# {"status":"ok"}

# Create a property and capture its id
PID=$(curl -s -X POST $BASE/properties \
  -H 'Content-Type: application/json' \
  -d '{"name":"Cedar Chalet, Faraya"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["id"])')

# Availability before booking: available
curl -s "$BASE/properties/$PID/availability?from=2026-07-01&to=2026-07-05"
# {"available":true,"conflicts":[]}

# Create a booking (201)
curl -s -X POST $BASE/bookings \
  -H 'Content-Type: application/json' \
  -d "{\"property-id\":\"$PID\",\"guest-name\":\"Layla\",\"check-in\":\"2026-07-01\",\"check-out\":\"2026-07-05\"}"

# Try to double-book the same dates (409)
curl -s -X POST $BASE/bookings \
  -H 'Content-Type: application/json' \
  -d "{\"property-id\":\"$PID\",\"guest-name\":\"Omar\",\"check-in\":\"2026-07-04\",\"check-out\":\"2026-07-06\"}"
# {"error":"those dates are not available"}

# Back-to-back stay starting on the checkout day (201, no conflict)
curl -s -X POST $BASE/bookings \
  -H 'Content-Type: application/json' \
  -d "{\"property-id\":\"$PID\",\"guest-name\":\"Nour\",\"check-in\":\"2026-07-05\",\"check-out\":\"2026-07-09\"}"

# Idempotent replay: the same key returns the same booking with 200, not a new one
curl -s -X POST $BASE/bookings \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-1' \
  -d "{\"property-id\":\"$PID\",\"guest-name\":\"Rami\",\"check-in\":\"2026-08-01\",\"check-out\":\"2026-08-04\"}"
curl -s -X POST $BASE/bookings \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-1' \
  -d "{\"property-id\":\"$PID\",\"guest-name\":\"Rami\",\"check-in\":\"2026-08-01\",\"check-out\":\"2026-08-04\"}"
```

### API summary

| Method | Path                                              | Purpose                               |
| ------ | ------------------------------------------------- | ------------------------------------- |
| GET    | `/health`                                         | Liveness                              |
| POST   | `/properties`                                     | Create a property                     |
| GET    | `/properties`                                     | List properties                       |
| GET    | `/properties/:id/availability?from=&to=`          | Availability and conflicts for a range |
| POST   | `/bookings`                                        | Create a booking (optional `Idempotency-Key`) |
| GET    | `/bookings`                                         | List bookings                         |
| GET    | `/bookings/:id`                                    | Fetch a booking                       |

`POST /bookings` returns `201` on success, `409` when the dates overlap, `200` on an idempotent
replay, `400` on validation failure, and `404` for an unknown property.

## Testing

```bash
clojure -X:test
```

This runs three suites against the `booking_test` database, which is reset between tests:

- **Unit** (`availability_test.clj`): the pure date logic, including the back-to-back edge case where
  one stay's checkout is the next stay's check-in and they must not conflict. No database.
- **Integration** (`bookings_test.clj`): end-to-end against a real Postgres and a running server.
  Create a booking, reject an overlap with `409`, allow a back-to-back stay, reflect bookings in the
  availability endpoint, and confirm an idempotent replay returns the same booking.
- **Concurrency** (`concurrency_test.clj`): the proof. Twenty threads, lined up on a latch, all try
  to book the same property for the same overlapping dates at once. Exactly one succeeds and the
  other nineteen are rejected as conflicts, and the database ends with a single confirmed booking for
  those dates. The test prints its result counts.

Sample run:

```
Concurrency test: 20 simultaneous bookings -> {:conflict 19, :created 1}

Ran 14 tests containing 50 assertions.
0 failures, 0 errors.
```

## Future work (not built)

- Channel sync to Airbnb and Booking.com, modeled as a domain event published to a queue (RabbitMQ)
  and consumed by per-channel workers.
- Payments and a deposit or hold flow.
- A per-night pricing engine, which fits naturally as more pure functions in the availability core.
- Multi-tenancy (per-host or per-agency isolation).
- Booking cancellation, which would free the dates by moving a row out of the `confirmed` status the
  exclusion constraint filters on.
