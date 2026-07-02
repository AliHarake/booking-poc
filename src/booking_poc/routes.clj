(ns booking-poc.routes
  "The composition root for routing: it gathers the route data from each feature
   slice into one Reitit router and applies the shared middleware (Malli
   coercion, Muuntaja content negotiation, exception handling).

   Handlers are plain [deps request] functions. `handling` closes over the deps
   map and adapts each one into a Ring handler, so the slices declare
   `(handling handler/create)` and never construct closures themselves. Each
   slice owns its own routes, handlers, data access, and schemas; this
   namespace only assembles them, owns the cross-cutting /health endpoint, and
   serves the OpenAPI/Swagger docs generated from the slices' Malli schemas."
  (:require [muuntaja.core :as muuntaja]
            [reitit.coercion.malli :as malli-coercion]
            [ring.util.http-response :as responses]
            [reitit.ring :as ring]
            [reitit.ring.coercion :as coercion]
            [reitit.ring.middleware.exception :as exception]
            [reitit.ring.middleware.muuntaja :as muuntaja-mw]
            [reitit.ring.middleware.parameters :as parameters]
            [reitit.swagger :as swagger]
            [reitit.swagger-ui :as swagger-ui]
            [booking-poc.bookings.routes :as bookings]
            [booking-poc.properties.routes :as properties]))

(defn- health [_]
  (responses/ok {:status "ok"}))

(def ^:private swagger-doc
  ["/swagger.json"
   {:get {:no-doc  true
          :swagger {:info {:title       "Booking API"
                           :description "Vacation-rental booking availability service."
                           :version     "0.1.0"}}
          :handler (swagger/create-swagger-handler)}}])

(defn router [deps]
  (let [handling (fn [handler] (fn [request] (handler deps request)))]
    (ring/router
     (into [swagger-doc
            ["/health" {:get {:no-doc true :handler health}}]]
           (concat (properties/routes handling)
                   (bookings/routes handling)))
     {:data {:coercion   malli-coercion/coercion
             :muuntaja   muuntaja/instance
             :middleware [swagger/swagger-feature
                          parameters/parameters-middleware
                          muuntaja-mw/format-negotiate-middleware
                          muuntaja-mw/format-response-middleware
                          exception/exception-middleware
                          muuntaja-mw/format-request-middleware
                          coercion/coerce-response-middleware
                          coercion/coerce-request-middleware]}})))

(defn handler
  "Build the top-level Ring handler from the deps map ({:db datasource}).
   Swagger UI is served at /, reading the generated spec from /swagger.json."
  [deps]
  (ring/ring-handler
   (router deps)
   (ring/routes
    (swagger-ui/create-swagger-ui-handler {:path "/" :url "/swagger.json"})
    (ring/create-default-handler))))
