(ns booking-poc.bookings.db
  "Data access and the create-booking operation for the bookings slice.
   db is the pooled datasource out of the deps map.

   The no-double-booking guarantee lives in the database (the no_overlap
   exclusion constraint), not here. create! simply inserts and translates the
   constraint violations Postgres raises into clean outcomes, so the guarantee
   holds even under concurrent requests."
  (:require [honey.sql :as sql]
            [booking-poc.bookings.availability :as availability]
            [booking-poc.db :as db])
  (:import [java.sql SQLException]))

;; Register the Postgres range-overlap operator so HoneySQL can emit `a && b`.
(sql/register-op! :&&)

;; SQLSTATE codes Postgres raises that we map to domain outcomes.
(def ^:private exclusion-violation "23P01") ; no_overlap: those dates are taken
(def ^:private unique-violation    "23505") ; idempotency_key already used

(defn list-all [db]
  (db/execute! db {:select   [:*]
                   :from     [:bookings]
                   :order-by [[:created-at :desc]]}))

(defn get-by-id [db id]
  (db/execute-one! db {:select [:*] :from [:bookings] :where [:= :id id]}))

(defn find-overlapping
  "Confirmed bookings for the property whose stay overlaps [check-in, check-out).
   The `&&` range-overlap test runs against the GiST index, so this stays cheap
   as bookings accumulate."
  [db property-id check-in check-out]
  (db/execute! db {:select   [:*]
                   :from     [:bookings]
                   :where    [:and
                              [:= :property-id property-id]
                              [:= :status "confirmed"]
                              [:&& :during [:daterange check-in check-out [:inline "[)"]]]]
                   :order-by [[:check-in :asc]]}))

(defn check-availability
  "Return {:available bool :conflicts [...]} for a property over [from, to).
   The database narrows to overlapping confirmed bookings; the pure core then
   produces the answer using the same rule the constraint enforces."
  [db property-id from to]
  (availability/availability-summary from to
                                     (find-overlapping db property-id from to)))

(defn- find-by-idempotency-key [db k]
  (db/execute-one! db {:select [:*] :from [:bookings] :where [:= :idempotency-key k]}))

(defn create!
  "Insert a confirmed booking and return one of:
     {:outcome :created  :booking b}   the booking was created
     {:outcome :conflict}              the dates overlap an existing booking
     {:outcome :replayed :booking b}   this idempotency-key was already used

   We do not check availability first and then insert: that read-then-write has
   a race. We insert and let the exclusion constraint be the single arbiter, so
   exactly one of several concurrent overlapping inserts can ever succeed.

   We do look up the idempotency-key up front. A replay of the same key inserts
   a row that violates both the unique key and (with the same dates) the overlap
   constraint, and Postgres does not promise which it reports first; the lookup
   makes a replay return the original booking deterministically. The unique-key
   catch below remains as the backstop for a concurrent first-use of a key."
  [db {:keys [property-id guest-name check-in check-out]} idempotency-key]
  (if-let [existing (and idempotency-key (find-by-idempotency-key db idempotency-key))]
    {:outcome :replayed :booking existing}
    (try
      {:outcome :created
       :booking (db/execute-one! db {:insert-into :bookings
                                     :values      [{:property-id     property-id
                                                    :guest-name      guest-name
                                                    :check-in        check-in
                                                    :check-out       check-out
                                                    :idempotency-key idempotency-key}]
                                     :returning   [:*]})}
      (catch SQLException e
        (condp = (.getSQLState e)
          exclusion-violation {:outcome :conflict}
          unique-violation    {:outcome :replayed
                               :booking (find-by-idempotency-key db idempotency-key)}
          (throw e))))))
