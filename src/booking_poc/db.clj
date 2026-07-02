(ns booking-poc.db
  "Datasource construction and small query helpers.
   HoneySQL builds the SQL, next.jdbc runs it, HikariCP pools the connections."
  (:require [honey.sql :as sql]
            [next.jdbc :as jdbc]
            [next.jdbc.connection :as connection]
            [next.jdbc.date-time]
            [next.jdbc.result-set :as rs])
  (:import [com.zaxxer.hikari HikariDataSource]
           [java.sql Date Timestamp]))

;; Read date/time columns as java.time values: `date` -> LocalDate, which the
;; pure availability core consumes directly, and `timestamptz` -> Instant, which
;; serializes to an ISO-8601 string. We extend ReadableColumn explicitly rather
;; than use next.jdbc.date-time's global read modes, because read-as-instant and
;; read-as-local disagree on date columns (the last one called wins). Requiring
;; next.jdbc.date-time above still gives us java.time support for write params.
(extend-protocol rs/ReadableColumn
  Date
  (read-column-by-label [^Date v _]     (.toLocalDate v))
  (read-column-by-index [^Date v _ _]   (.toLocalDate v))
  Timestamp
  (read-column-by-label [^Timestamp v _]   (.toInstant v))
  (read-column-by-index [^Timestamp v _ _] (.toInstant v)))

(def opts
  "next.jdbc options shared across the app: return rows as plain kebab-case
   keyword maps, so `check_in` becomes `:check-in`."
  {:builder-fn rs/as-unqualified-kebab-maps})

(defn make-datasource
  "Build a pooled datasource from a db spec, for example
   {:dbtype \"postgresql\" :host .. :port .. :dbname .. :username .. :password ..}.
   HikariCP expects :username/:password (not :user)."
  ^HikariDataSource [db-spec]
  (connection/->pool HikariDataSource db-spec))

(defn execute!
  "Run a HoneySQL statement against db (a datasource) and return row maps."
  [db sql-map]
  (jdbc/execute! db (sql/format sql-map) opts))

(defn execute-one!
  "Run a HoneySQL statement against db and return the first row map, or nil."
  [db sql-map]
  (jdbc/execute-one! db (sql/format sql-map) opts))
