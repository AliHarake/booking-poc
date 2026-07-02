(ns booking-poc.bookings.availability
  "The bookings slice's functional core: pure availability logic with no I/O or
   database access, so it is fast and trivially testable.

   All dates are java.time.LocalDate. Ranges are half-open [check-in, check-out):
   the check-in day is occupied, the check-out day is free for the next guest.
   This mirrors the daterange '[)' bounds enforced in the database."
  (:import [java.time LocalDate]
           [java.time.temporal ChronoUnit]))

(defn valid-range?
  "True when check-out is strictly after check-in (a stay is at least one night)."
  [^LocalDate check-in ^LocalDate check-out]
  (.isBefore check-in check-out))

(defn nights
  "Number of nights in the half-open interval [check-in, check-out)."
  [^LocalDate check-in ^LocalDate check-out]
  (.between ChronoUnit/DAYS check-in check-out))

(defn overlaps?
  "True when two half-open ranges share at least one night. Back-to-back stays,
   where one range's check-out equals the other's check-in, do not overlap."
  [^LocalDate a-in ^LocalDate a-out ^LocalDate b-in ^LocalDate b-out]
  (and (.isBefore a-in b-out)
       (.isBefore b-in a-out)))

(defn availability-summary
  "Given a requested range and a collection of existing bookings (maps with
   :check-in and :check-out), return {:available bool :conflicts [...]}.
   Conflicts are the existing bookings whose ranges overlap the request."
  [^LocalDate req-in ^LocalDate req-out existing]
  (let [conflicts (filterv (fn [{:keys [check-in check-out]}]
                             (overlaps? req-in req-out check-in check-out))
                           existing)]
    {:available (empty? conflicts)
     :conflicts conflicts}))
