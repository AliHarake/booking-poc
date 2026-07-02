(ns booking-poc.bookings.specs
  "Malli schemas for the bookings slice, including the availability read models."
  (:import [java.time LocalDate]))

(defn valid-date-string?
  "True when s parses as an ISO-8601 calendar date, for example 2026-07-01.
   Rejects malformed or impossible dates such as 2026-13-40."
  [s]
  (and (string? s)
       (try (LocalDate/parse s) true
            (catch Exception _ false))))

(def date-string
  "A calendar date carried over JSON as an ISO-8601 string."
  [:and {:error/message "must be a valid ISO-8601 date, for example 2026-07-01"}
   :string
   [:fn valid-date-string?]])

(def Booking
  [:map
   [:id :uuid]
   [:property-id :uuid]
   [:guest-name :string]
   [:check-in date-string]
   [:check-out date-string]
   [:status :string]
   [:idempotency-key {:optional true} [:maybe :string]]
   [:created-at :string]])

(def CreateBooking
  [:map
   [:property-id :uuid]
   [:guest-name [:string {:min 1}]]
   [:check-in date-string]
   [:check-out date-string]])

(def AvailabilityQuery
  [:map
   [:from date-string]
   [:to date-string]])

(def AvailabilityResult
  [:map
   [:available :boolean]
   [:conflicts [:vector Booking]]])

(def ErrorResponse
  [:map
   [:error :string]])
