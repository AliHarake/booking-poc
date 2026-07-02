(ns booking-poc.bookings.availability-test
  "Pure-logic unit tests for the bookings availability core. No database, no I/O."
  (:require [clojure.test :refer [deftest is testing]]
            [booking-poc.bookings.availability :as a])
  (:import [java.time LocalDate]))

(defn- d [s] (LocalDate/parse s))

(deftest valid-range?-test
  (testing "check-out must be strictly after check-in"
    (is (a/valid-range? (d "2026-07-01") (d "2026-07-02")))
    (is (a/valid-range? (d "2026-07-01") (d "2026-07-05")))
    (is (not (a/valid-range? (d "2026-07-01") (d "2026-07-01"))) "same day is not a stay")
    (is (not (a/valid-range? (d "2026-07-05") (d "2026-07-01"))) "reversed is invalid")))

(deftest nights-test
  (testing "nights count the half-open interval [check-in, check-out)"
    (is (= 1 (a/nights (d "2026-07-01") (d "2026-07-02"))))
    (is (= 4 (a/nights (d "2026-07-01") (d "2026-07-05"))))))

(deftest overlaps?-test
  (testing "ranges that share nights overlap"
    (is (a/overlaps? (d "2026-07-01") (d "2026-07-05")
                     (d "2026-07-03") (d "2026-07-07")) "partial overlap")
    (is (a/overlaps? (d "2026-07-01") (d "2026-07-10")
                     (d "2026-07-03") (d "2026-07-04")) "one contained in the other")
    (is (a/overlaps? (d "2026-07-01") (d "2026-07-05")
                     (d "2026-07-01") (d "2026-07-05")) "identical ranges"))
  (testing "back-to-back stays do NOT overlap (checkout day frees the room)"
    (is (not (a/overlaps? (d "2026-07-01") (d "2026-07-05")
                          (d "2026-07-05") (d "2026-07-09")))
        "guest B checks in the day guest A checks out")
    (is (not (a/overlaps? (d "2026-07-05") (d "2026-07-09")
                          (d "2026-07-01") (d "2026-07-05")))
        "order of arguments does not matter"))
  (testing "fully separate ranges do not overlap"
    (is (not (a/overlaps? (d "2026-07-01") (d "2026-07-05")
                          (d "2026-07-20") (d "2026-07-25"))))))

(deftest availability-summary-test
  (let [req-in  (d "2026-07-10")
        req-out (d "2026-07-15")]
    (testing "no existing bookings means available with no conflicts"
      (let [r (a/availability-summary req-in req-out [])]
        (is (true? (:available r)))
        (is (empty? (:conflicts r)))))
    (testing "an overlapping booking makes the range unavailable and is reported"
      (let [overlap {:id 1 :check-in (d "2026-07-12") :check-out (d "2026-07-18")}
            r (a/availability-summary req-in req-out [overlap])]
        (is (false? (:available r)))
        (is (= [overlap] (:conflicts r)))))
    (testing "a back-to-back booking does not conflict"
      (let [adjacent {:id 2 :check-in (d "2026-07-15") :check-out (d "2026-07-20")}
            r (a/availability-summary req-in req-out [adjacent])]
        (is (true? (:available r)))
        (is (empty? (:conflicts r)))))
    (testing "only the overlapping bookings are returned as conflicts"
      (let [before   {:id 3 :check-in (d "2026-07-01") :check-out (d "2026-07-05")}
            overlap  {:id 4 :check-in (d "2026-07-14") :check-out (d "2026-07-16")}
            after    {:id 5 :check-in (d "2026-07-20") :check-out (d "2026-07-25")}
            r (a/availability-summary req-in req-out [before overlap after])]
        (is (false? (:available r)))
        (is (= [overlap] (:conflicts r)))))))
