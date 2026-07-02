(ns booking-poc.bookings.routes
  "Route data for the bookings slice (bookings and property availability),
   composed into the global router. `handling` (built in the composition root)
   closes over the deps map and adapts each [deps request] handler into a
   plain Ring handler."
  (:require [booking-poc.bookings.handler :as handler]
            [booking-poc.bookings.specs :as specs]))

(def ^:private id-path
  {:path [:map [:id :uuid]]})

(defn routes [handling]
  [["/properties/:id/availability"
    {:swagger {:tags ["bookings"]}
     :get {:parameters (assoc id-path :query specs/AvailabilityQuery)
           :responses  {200 {:body specs/AvailabilityResult}
                        400 {:body specs/ErrorResponse}
                        404 {:body specs/ErrorResponse}}
           :handler    (handling handler/availability)}}]

   ["/bookings"
    {:swagger {:tags ["bookings"]}
     :get  {:responses {200 {:body [:vector specs/Booking]}}
            :handler   (handling handler/list-all)}
     :post {:parameters {:body specs/CreateBooking}
            :responses   {200 {:body specs/Booking}
                          201 {:body specs/Booking}
                          400 {:body specs/ErrorResponse}
                          404 {:body specs/ErrorResponse}
                          409 {:body specs/ErrorResponse}}
            :handler     (handling handler/create)}}]

   ["/bookings/:id"
    {:swagger {:tags ["bookings"]}
     :get {:parameters id-path
           :responses  {200 {:body specs/Booking}
                        404 {:body specs/ErrorResponse}}
           :handler    (handling handler/get-one)}}]])
