(ns booking-poc.concurrency-test
  "The proof of correctness. Many threads try to book the same property for the
   same overlapping dates at the same instant. The database exclusion constraint
   must let exactly one succeed and reject all the rest. This is what a
   check-then-insert in application code cannot guarantee."
  (:require [clojure.test :refer [deftest is use-fixtures]]
            [booking-poc.bookings.db :as bookings]
            [booking-poc.properties.db :as properties]
            [booking-poc.test-db :as tdb])
  (:import [java.time LocalDate]
           [java.util.concurrent CountDownLatch]))

(use-fixtures :once tdb/with-system)
(use-fixtures :each tdb/clean-tables)

(def ^:private racers 20)

(deftest exactly-one-of-many-concurrent-bookings-wins
  (let [db      tdb/*db*
        pid     (:id (properties/create! db "Contested Villa"))
        check-in  (LocalDate/parse "2026-12-20")
        check-out (LocalDate/parse "2026-12-27")
        ;; A latch lines every thread up so they fire as close to simultaneously
        ;; as possible, instead of racing the future scheduler one at a time.
        latch   (CountDownLatch. 1)
        attempts (mapv (fn [i]
                         (future
                           (.await latch)
                           (bookings/create!
                            db
                            {:property-id pid
                             :guest-name  (str "Racer-" i)
                             :check-in    check-in
                             :check-out   check-out}
                            nil)))
                       (range racers))
        _        (.countDown latch)
        outcomes (frequencies (map (comp :outcome deref) attempts))]
    (println (format "Concurrency test: %d simultaneous bookings -> %s" racers outcomes))
    (is (= 1 (get outcomes :created 0))
        "exactly one concurrent booking is created")
    (is (= (dec racers) (get outcomes :conflict 0))
        "every other concurrent booking is rejected as a conflict")
    (is (= 1 (count (bookings/find-overlapping db pid check-in check-out)))
        "the database holds exactly one confirmed booking for the contested dates")))
