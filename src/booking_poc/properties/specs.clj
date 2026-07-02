(ns booking-poc.properties.specs
  "Malli schemas for the properties slice.")

(def Property
  [:map
   [:id :uuid]
   [:name :string]
   [:created-at :string]])

(def CreateProperty
  [:map
   [:name [:string {:min 1}]]])
