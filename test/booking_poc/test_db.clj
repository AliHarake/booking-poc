(ns booking-poc.test-db
  "Test support: a disposable database and a real running server.

   Tests run against the booking_test database (created by docker-compose). The
   :once fixture migrates it and starts the actual Undertow server with the real
   routes; the :each fixture truncates the tables so every test starts clean.
   The HTTP helpers drive the server over the loopback interface with the JDK
   HttpClient, so these are genuine end-to-end tests."
  (:require [jsonista.core :as json]
            [migratus.core :as migratus]
            [next.jdbc :as jdbc]
            [ring.adapter.undertow :refer [run-undertow]]
            [booking-poc.db :as db]
            [booking-poc.routes :as routes])
  (:import [java.net URI]
           [java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers
            HttpResponse HttpResponse$BodyHandlers]
           [com.zaxxer.hikari HikariDataSource]))

(defn- env [k default] (or (System/getenv k) default))

(defn test-config []
  {:dbtype          "postgresql"
   :host            (env "DB_HOST" "localhost")
   :port            (parse-long (env "DB_PORT" "5432"))
   :dbname          (env "TEST_DB_NAME" "booking_test")
   :username        (env "DB_USER" "booking")
   :password        (env "DB_PASSWORD" "booking")
   ;; Headroom so the concurrency test's racers all hit the database at once
   ;; rather than queueing behind a small pool. minimumIdle is kept low so the
   ;; pool stays lean except during that burst (HikariCP otherwise defaults
   ;; minimumIdle to maximumPoolSize and eagerly opens every connection).
   :maximumPoolSize 24
   :minimumIdle     2})

(def ^:dynamic *db* nil)
(def ^:dynamic *base-url* nil)

(def ^:private test-port 14567)

(defn with-system
  "clojure.test :once fixture: migrate the test database and start the server."
  [f]
  (let [db (db/make-datasource (test-config))]
    (migratus/migrate {:store :database :migration-dir "migrations" :db {:datasource db}})
    (let [server (run-undertow (routes/handler {:db db}) {:port test-port :host "127.0.0.1"})]
      (try
        (binding [*db*       db
                  *base-url* (str "http://127.0.0.1:" test-port)]
          (f))
        (finally
          (.stop server)
          (.close ^HikariDataSource db))))))

(defn clean-tables
  "clojure.test :each fixture: reset the tables between tests."
  [f]
  (jdbc/execute! *db* ["TRUNCATE bookings, properties CASCADE"])
  (f))

;; HTTP helpers.

(def ^:private ^HttpClient client (HttpClient/newHttpClient))
(def ^:private mapper json/keyword-keys-object-mapper)

(defn- send! [^HttpRequest req]
  (let [^HttpResponse resp (.send client req (HttpResponse$BodyHandlers/ofString))
        body (.body resp)]
    {:status (.statusCode resp)
     :body   (when (seq body) (json/read-value body mapper))}))

(defn GET [path]
  (send! (-> (HttpRequest/newBuilder (URI/create (str *base-url* path)))
             (.header "Accept" "application/json")
             (.GET)
             (.build))))

(defn POST [path body & {:keys [headers]}]
  (let [builder (-> (HttpRequest/newBuilder (URI/create (str *base-url* path)))
                    (.header "Content-Type" "application/json")
                    (.header "Accept" "application/json")
                    (.POST (HttpRequest$BodyPublishers/ofString (json/write-value-as-string body))))]
    (doseq [[k v] headers] (.header builder k v))
    (send! (.build builder))))
