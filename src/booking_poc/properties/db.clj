(ns booking-poc.properties.db
  "Data access for the properties slice. HoneySQL statements run through the
   shared db helpers; db is the pooled datasource out of the deps map."
  (:require [booking-poc.db :as db]))

(defn create! [db name]
  (db/execute-one! db {:insert-into :properties
                       :values      [{:name name}]
                       :returning   [:*]}))

(defn list-all [db]
  (db/execute! db {:select   [:*]
                   :from     [:properties]
                   :order-by [[:created-at :asc]]}))

(defn get-by-id [db id]
  (db/execute-one! db {:select [:*] :from [:properties] :where [:= :id id]}))
