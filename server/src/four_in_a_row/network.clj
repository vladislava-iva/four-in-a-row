
(ns four-in-a-row.network
    (:require [four-in-a-row.state :as state]
            [four-in-a-row.game :as game]
            [clojure.string :as str])
  (:import [java.net ServerSocket Socket]
           [java.io BufferedReader InputStreamReader PrintWriter]
           [java.util UUID]))

(def port 5050)

;; Таблица сетевых подключений тоже хранится через STM
(def connections (ref {}))

;; Отправить сообщение одному клиенту
(defn send-message [player-id message]
  (when-let [writer (get @connections player-id)]
    (.println ^PrintWriter writer message)))

;; Отправить сообщение всем подключённым клиентам
(defn broadcast [message]
  (doseq [[_ writer] @connections]
    (.println ^PrintWriter writer message)))
;; Рассылка всем, кроме указанного игрока
(defn broadcast-except [excluded-id message]
  (doseq [[player-id writer] @connections
          :when (not= player-id excluded-id)]
    (.println ^PrintWriter writer message)))

;; Рассылка актуального состояния игры
(defn broadcast-state []
  (broadcast (str "STATE " (pr-str (state/get-state)))))

;; Обработка одной команды

(defn handle-command [player-id command joined?]
  (let [parts (str/split (str/trim command) #"\s+" 2)
        action (str/lower-case (first parts))
        argument (some-> (second parts) str/trim)]

    (case action

      ("join" "подключиться")
      (cond
        joined?
        (do
          (send-message player-id "ERROR Already joined")
          [true true])

        (str/blank? argument)
        (do
          (send-message player-id "ERROR Enter your name")
          [true false])

        :else
        (let [result (state/register-player! player-id argument)]
          (if (:success result)
            (do
              (send-message
               player-id
               (str "WELCOME "
                    (str/upper-case
                     (name (get-in result [:player :color])))))

              (broadcast-except player-id "PLAYER_JOINED")

              (when (= :playing (:status (state/get-state)))
                (broadcast "STARTED"))

              (broadcast-state)

              [true true])

            (do
              (send-message player-id
                            (str "ERROR " (:error result)))
              [true false]))))

      ("state" "состояние")
      (if joined?
        (do
          (send-message player-id (pr-str (state/get-state)))
          [true true])
        (do
          (send-message player-id "ERROR Join first")
          [true false]))

      ("quit" "выйти")
      (do
        (send-message player-id "BYE")
        [false joined?])

        ("move" "ход")
        (if-not joined?
        (do
            (send-message player-id "ERROR Join first")
            [true false])

        (if (str/blank? argument)
            (do
            (send-message player-id "ERROR Enter column number")
            [true true])

            (let [column (try
                        (Integer/parseInt argument)
                        (catch NumberFormatException _ nil))]

            (if (nil? column)
                (do
                (send-message player-id "ERROR Column must be a number")
                [true true])

                (let [result
                    (state/make-player-move!
                    player-id column game/make-move)]

                (if (:success result)
                    (do
                    (broadcast-state)

                    (case (:status result)
                        :won
                        (broadcast
                        (str "WIN " (str/upper-case (name (:winner result)))))

                        :draw
                        (broadcast "DRAW")

                        nil)

                    [true true])

                    (do
                    (send-message player-id
                                    (str "ERROR " (:error result)))
                    [true true])))))))


      (do
        (send-message player-id "ERROR Unknown command")
        [true joined?]))))

;; Обслуживание одного клиента

(defn handle-client [^Socket socket]
  (let [player-id (str (UUID/randomUUID))
        reader (BufferedReader.
                (InputStreamReader. (.getInputStream socket) "UTF-8"))
        writer (PrintWriter. (.getOutputStream socket) true)]

    (dosync
      (alter connections assoc player-id writer))

    (try
      (.println writer "CONNECTED")

      (loop [joined? false]
        (when-let [line (.readLine reader)]
          (let [[continue? new-joined?]
                (handle-command player-id line joined?)]

            (when continue?
              (recur new-joined?)))))

      (finally
        (dosync
          (alter connections dissoc player-id))

        (when (state/remove-player! player-id)
          (broadcast "PLAYER_LEFT")
          (broadcast-state))

        (.close socket)))))

;; Запуск TCP-сервера
(defn start-server []
  (with-open [server (ServerSocket. port)]
    (println (str "Server started on port " port))
    (while true
      (let [socket (.accept server)]
        (future
          (handle-client socket))))))

(defn -main [& args]
  (start-server))
