(ns booking-poc.properties.routes
  "Route data for the properties slice, composed into the global router.
   `handling` (built in the composition root) closes over the deps map and
   adapts each [deps request] handler into a plain Ring handler."
  (:require [booking-poc.properties.handler :as handler]
            [booking-poc.properties.specs :as specs]))

(defn routes [handling]
  [["/properties"
    {:swagger {:tags ["properties"]}
     :post {:parameters {:body specs/CreateProperty}
            :responses  {201 {:body specs/Property}}
            :handler    (handling handler/create)}
     :get  {:responses {200 {:body [:vector specs/Property]}}
            :handler   (handling handler/list-all)}}]])
