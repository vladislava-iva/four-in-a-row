
(ns four-in-a-row.core
  (:require [four-in-a-row.network :as network])
  (:gen-class))

(defn -main [& args]
  (network/start-server))
