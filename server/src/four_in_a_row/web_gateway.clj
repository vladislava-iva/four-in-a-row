
(ns four-in-a-row.web-gateway
  (:require [org.httpkit.server :as http])
  (:import [java.net Socket]
           [java.io BufferedReader InputStreamReader PrintWriter]))

(def tcp-host "127.0.0.1")
(def tcp-port 5050)
(def ws-port 8080)

(defn websocket-handler [request]
  (http/with-channel request channel
    (try
      (let [socket (Socket. tcp-host tcp-port)
            reader (BufferedReader.
                    (InputStreamReader.
                     (.getInputStream socket) "UTF-8"))
            writer (PrintWriter.
                    (.getOutputStream socket) true)]

        (http/on-close channel
          (fn [_]
            (.close socket)))

        (http/on-receive channel
          (fn [message]
            (.println writer message)))

        (future
          (try
            (loop []
              (when-let [line (.readLine reader)]
                (http/send! channel line)
                (recur)))
            (catch Exception _
              nil)
            (finally
              (.close socket)))))

      (catch Exception e
        (http/send! channel
                    (str "ERROR " (.getMessage e)))
        (http/close channel)))))

(defn -main [& args]
  (http/run-server websocket-handler {:port ws-port})
  (println (str "WebSocket gateway started on port " ws-port)))

