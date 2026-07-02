(ns booking-poc.bookings-test
  "End-to-end integration tests against a real Postgres and a running server:
   creating bookings, rejecting overlaps, back-to-back stays, availability, and
   idempotent replay."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [booking-poc.test-db :as tdb]))

(use-fixtures :once tdb/with-system)
(use-fixtures :each tdb/clean-tables)

(defn- new-property! [name]
  (get-in (tdb/POST "/properties" {:name name}) [:body :id]))

(defn- booking [property-id check-in check-out & [guest]]
  {:property-id property-id
   :guest-name  (or guest "Guest")
   :check-in    check-in
   :check-out   check-out})

(deftest creates-a-property
  (let [resp (tdb/POST "/properties" {:name "Cedar Chalet"})]
    (is (= 201 (:status resp)))
    (is (= "Cedar Chalet" (get-in resp [:body :name])))
    (is (some? (get-in resp [:body :id])))))

(deftest creates-a-booking
  (let [pid  (new-property! "Villa")
        resp (tdb/POST "/bookings" (booking pid "2026-07-01" "2026-07-05" "Layla"))]
    (is (= 201 (:status resp)))
    (is (= "confirmed" (get-in resp [:body :status])))
    (is (= "Layla" (get-in resp [:body :guest-name])))))

(deftest rejects-overlapping-booking-with-409
  (let [pid (new-property! "Villa")]
    (is (= 201 (:status (tdb/POST "/bookings" (booking pid "2026-07-01" "2026-07-05")))))
    (testing "an overlapping range is rejected with a clean 409"
      (let [resp (tdb/POST "/bookings" (booking pid "2026-07-04" "2026-07-08"))]
        (is (= 409 (:status resp)))
        (is (= "those dates are not available" (get-in resp [:body :error])))))))

(deftest allows-back-to-back-bookings
  (let [pid (new-property! "Villa")]
    (is (= 201 (:status (tdb/POST "/bookings" (booking pid "2026-07-01" "2026-07-05")))))
    (testing "the checkout day is free for the next guest"
      (is (= 201 (:status (tdb/POST "/bookings" (booking pid "2026-07-05" "2026-07-09"))))))))

(deftest lists-bookings
  (let [pid (new-property! "Villa")]
    (testing "empty list before any booking"
      (let [resp (tdb/GET "/bookings")]
        (is (= 200 (:status resp)))
        (is (empty? (:body resp)))))
    (tdb/POST "/bookings" (booking pid "2026-07-01" "2026-07-05" "Layla"))
    (tdb/POST "/bookings" (booking pid "2026-07-10" "2026-07-14" "Omar"))
    (testing "lists every booking with its id"
      (let [resp (tdb/GET "/bookings")]
        (is (= 200 (:status resp)))
        (is (= 2 (count (:body resp))))
        (is (every? :id (:body resp)))))))

(deftest availability-reflects-bookings
  (let [pid (new-property! "Villa")]
    (testing "available before any booking"
      (let [resp (tdb/GET (str "/properties/" pid "/availability?from=2026-07-01&to=2026-07-05"))]
        (is (= 200 (:status resp)))
        (is (true? (get-in resp [:body :available])))
        (is (empty? (get-in resp [:body :conflicts])))))
    (tdb/POST "/bookings" (booking pid "2026-07-01" "2026-07-05"))
    (testing "unavailable, with the conflict reported, after an overlapping booking"
      (let [resp (tdb/GET (str "/properties/" pid "/availability?from=2026-07-03&to=2026-07-08"))]
        (is (= 200 (:status resp)))
        (is (false? (get-in resp [:body :available])))
        (is (= 1 (count (get-in resp [:body :conflicts]))))))))

(deftest idempotent-replay-returns-the-same-booking
  (let [pid     (new-property! "Villa")
        body    (booking pid "2026-07-01" "2026-07-05" "Rami")
        first*  (tdb/POST "/bookings" body :headers {"Idempotency-Key" "abc-123"})
        replay  (tdb/POST "/bookings" body :headers {"Idempotency-Key" "abc-123"})]
    (is (= 201 (:status first*)))
    (is (= 200 (:status replay)) "a replay is acknowledged, not created again")
    (is (= (get-in first* [:body :id]) (get-in replay [:body :id]))
        "the replay returns the original booking")))

(deftest rejects-invalid-body-with-400
  (let [pid  (new-property! "Villa")
        resp (tdb/POST "/bookings" {:property-id pid     ; guest-name missing
                                    :check-in    "2026-07-01"
                                    :check-out   "2026-07-05"})]
    (is (= 400 (:status resp)))))

(deftest unknown-booking-returns-404
  (is (= 404 (:status (tdb/GET "/bookings/00000000-0000-0000-0000-000000000000")))))
