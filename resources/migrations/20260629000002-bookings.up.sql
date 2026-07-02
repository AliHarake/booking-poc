-- btree_gist lets a single GiST index mix the equality test on property_id
-- with the range overlap test on the daterange, which the no_overlap
-- exclusion constraint below relies on.
CREATE EXTENSION IF NOT EXISTS btree_gist;
--;;
CREATE TABLE bookings (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  property_id     uuid NOT NULL REFERENCES properties(id),
  guest_name      text NOT NULL,
  check_in        date NOT NULL,
  check_out       date NOT NULL,
  status          text NOT NULL DEFAULT 'confirmed',
  idempotency_key text UNIQUE,
  -- '[)' = check-in inclusive, check-out exclusive. The checkout day is free
  -- for the next guest, which is the correct hotel-night semantics.
  during          daterange GENERATED ALWAYS AS (daterange(check_in, check_out, '[)')) STORED,
  created_at      timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT valid_dates CHECK (check_out > check_in),
  -- The double-booking guarantee. Two confirmed bookings for the same property
  -- whose date ranges overlap cannot both exist. Enforced in the database, so
  -- it holds even under concurrent inserts (no application-level race possible).
  CONSTRAINT no_overlap  EXCLUDE USING gist (property_id WITH =, during WITH &&)
                         WHERE (status = 'confirmed')
);
