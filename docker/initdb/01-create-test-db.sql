-- Runs once on first container start, as the booking superuser.
-- Creates the database used by the test suite (clojure -X:test).
CREATE DATABASE booking_test OWNER booking;
