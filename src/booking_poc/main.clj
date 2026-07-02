(ns booking-poc.main
  "Entry point. Starts the Integrant system and blocks, halting cleanly on
   shutdown (Ctrl-C / SIGTERM)."
  (:require [integrant.core :as ig]
            [booking-poc.system :as system]))

(defn -main [& _args]
  (let [cfg    (system/config)
        system (ig/init cfg)]
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. (fn [] (ig/halt! system))))
    (println (str "booking service listening on port "
                  (get-in cfg [::system/server :port])))
    @(promise)))
