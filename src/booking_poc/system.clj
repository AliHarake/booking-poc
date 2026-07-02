(ns booking-poc.system
  "Integrant system: the database connection pool, schema migrations, and the
   web server as lifecycle components. The server depends on the migrations
   component as well as the pool, so the schema is in place before any request
   is served."
  (:require [integrant.core :as ig]
            [migratus.core :as migratus]
            [ring.adapter.undertow :refer [run-undertow]]
            [booking-poc.db :as db]
            [booking-poc.routes :as routes])
  (:import [com.zaxxer.hikari HikariDataSource]))

(defn- env [k default]
  (or (System/getenv k) default))

(defn config
  "Build the Integrant config from the environment, with sensible local defaults."
  []
  {::db         {:dbtype   "postgresql"
                 :host     (env "DB_HOST" "localhost")
                 :port     (parse-long (env "DB_PORT" "5432"))
                 :dbname   (env "DB_NAME" "booking")
                 :username (env "DB_USER" "booking")
                 :password (env "DB_PASSWORD" "booking")}
   ::migrations {:datasource (ig/ref ::db)}
   ::server     {:datasource (ig/ref ::db)
                 :migrations (ig/ref ::migrations) ; ordering: migrate before serving
                 :port       (parse-long (env "PORT" "7878"))}})

(defmethod ig/init-key ::db [_ db-spec]
  (db/make-datasource db-spec))

(defmethod ig/halt-key! ::db [_ ^HikariDataSource db]
  (.close db))

(defmethod ig/init-key ::migrations [_ {:keys [datasource]}]
  (let [cfg {:store         :database
             :migration-dir "migrations"
             :db            {:datasource datasource}}]
    (migratus/migrate cfg)
    cfg))

(defmethod ig/init-key ::server [_ {:keys [datasource port]}]
  ;; deps is the injection map handed to every handler via `handling`.
  (run-undertow (routes/handler {:db datasource}) {:port port :host "0.0.0.0"}))

(defmethod ig/halt-key! ::server [_ server]
  (.stop server))
