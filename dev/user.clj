(ns user
  "REPL helpers for starting and stopping the Integrant system during
   development. Start a REPL with `clojure -M:dev`, then call (start), (restart),
   or (stop)."
  (:require [integrant.core :as ig]
            [booking-poc.system :as system]))

(defonce ^:private running (atom nil))

(defn start
  "Start the system (idempotent: halts a running one first)."
  []
  (when @running (ig/halt! @running))
  (reset! running (ig/init (system/config)))
  :started)

(defn stop
  "Stop the running system."
  []
  (when @running
    (ig/halt! @running)
    (reset! running nil))
  :stopped)

(defn restart
  "Restart the system."
  []
  (stop)
  (start))
