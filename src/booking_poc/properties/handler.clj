(ns booking-poc.properties.handler
  "Ring handlers for the properties slice. Handlers take the deps map and the
   request (they are wired through the `handling` wrapper in the composition
   root); `present` is the JSON wire form."
  (:require [ring.util.http-response :as responses]
            [booking-poc.properties.db :as db]))

(defn present [p]
  (when p
    {:id         (:id p)
     :name       (:name p)
     :created-at (str (:created-at p))}))

(defn create [{:keys [db]} request]
  (let [{:keys [name]} (get-in request [:parameters :body])
        property       (db/create! db name)]
    (responses/created (str "/properties/" (:id property)) (present property))))

(defn list-all [{:keys [db]} _request]
  (responses/ok (mapv present (db/list-all db))))
