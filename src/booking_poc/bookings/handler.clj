(ns booking-poc.bookings.handler
  "Ring handlers for the bookings slice, including the property availability
   read. Handlers take the deps map and the request (wired through `handling`
   in the composition root), parse validated date strings into LocalDate, call
   the slice's data access and the pure availability core, and shape the HTTP
   response. The property-existence check reaches into the properties slice,
   since a booking references a property."
  (:require [ring.util.http-response :as responses]
            [booking-poc.bookings.availability :as availability]
            [booking-poc.bookings.db :as db]
            [booking-poc.properties.db :as properties])
  (:import [java.time LocalDate]))

(defn present [b]
  (when b
    {:id              (:id b)
     :property-id     (:property-id b)
     :guest-name      (:guest-name b)
     :check-in        (str (:check-in b))
     :check-out       (str (:check-out b))
     :status          (:status b)
     :idempotency-key (:idempotency-key b)
     :created-at      (str (:created-at b))}))

(defn present-availability [{:keys [available conflicts]}]
  {:available available
   :conflicts (mapv present conflicts)})

(defn availability [{:keys [db]} request]
  (let [property-id       (get-in request [:parameters :path :id])
        {:keys [from to]} (get-in request [:parameters :query])
        from* (LocalDate/parse from)
        to*   (LocalDate/parse to)]
    (cond
      (not (availability/valid-range? from* to*))
      (responses/bad-request {:error "from must be before to"})

      (nil? (properties/get-by-id db property-id))
      (responses/not-found {:error "property not found"})

      :else
      (responses/ok (present-availability
                     (db/check-availability db property-id from* to*))))))

(defn create [{:keys [db]} request]
  (let [{:keys [property-id guest-name check-in check-out]} (get-in request [:parameters :body])
        idempotency-key (get-in request [:headers "idempotency-key"])
        check-in*  (LocalDate/parse check-in)
        check-out* (LocalDate/parse check-out)]
    (cond
      (not (availability/valid-range? check-in* check-out*))
      (responses/bad-request {:error "check-out must be after check-in"})

      (nil? (properties/get-by-id db property-id))
      (responses/not-found {:error "property not found"})

      :else
      (let [params {:property-id property-id
                    :guest-name  guest-name
                    :check-in    check-in*
                    :check-out   check-out*}
            {:keys [outcome booking]} (db/create! db params idempotency-key)]
        (case outcome
          :created  (responses/created (str "/bookings/" (:id booking)) (present booking))
          :replayed (responses/ok (present booking))
          :conflict (responses/conflict {:error "those dates are not available"}))))))

(defn list-all [{:keys [db]} _request]
  (responses/ok (mapv present (db/list-all db))))

(defn get-one [{:keys [db]} request]
  (let [id (get-in request [:parameters :path :id])]
    (if-let [b (db/get-by-id db id)]
      (responses/ok (present b))
      (responses/not-found {:error "booking not found"}))))
