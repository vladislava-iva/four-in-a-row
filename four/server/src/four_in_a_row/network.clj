(ns four-in-a-row.network
  (:require [clojure.string :as str]
            [four-in-a-row.state :as state]
            [four-in-a-row.game :as game])
  (:import [java.io BufferedReader
            InputStreamReader
            OutputStreamWriter
            PrintWriter]
           [java.net ServerSocket SocketException URLDecoder URLEncoder]
           [java.util UUID]))

(def port 5050)

(defonce connections (atom {}))
(defonce server-socket (atom nil))

(defn- encode-token [value]
  (URLEncoder/encode (str (or value "")) "UTF-8"))

(defn- decode-token [value]
  (try
    (URLDecoder/decode value "UTF-8")
    (catch Exception _ nil)))

(defn- mark-legacy! [client-id]
  (swap! connections assoc-in [client-id :legacy?] true))

(defn- legacy-client? [client-id]
  (boolean (get-in @connections [client-id :legacy?])))

(defn- send-lines! [client-id lines]
  (when-let [connection (get @connections client-id)]
    (let [writer (:writer connection)]
      (try
        (locking writer
          (doseq [line lines]
            (.println ^PrintWriter writer (str line)))
          (.flush ^PrintWriter writer)
          (not (.checkError ^PrintWriter writer)))
        (catch Exception _ false)))))

(defn- send-line! [client-id line]
  (send-lines! client-id [line]))

(defn- send-error! [client-id text]
  (send-line! client-id (str "ERROR " text)))

(defn- room-list-lines []
  (vec
    (concat
      ["ROOMS_BEGIN"]
      (map (fn [room]
             (str "ROOM "
                  (:id room) " "
                  (encode-token (:name room)) " "
                  (name (:status room)) " "
                  (:player-count room) " "
                  (:spectator-count room) " "
                  (boolean (:has-bot room))))
           (state/list-rooms))
      ["ROOMS_END"])))

(defn- send-room-list! [client-id]
  (send-lines! client-id (room-list-lines)))

(defn- broadcast-lobby! []
  (let [lines (room-list-lines)]
    (doseq [[client-id conn] @connections
            :when (not (:legacy? conn))]
      (send-lines! client-id lines))))

(defn- room-state-line [room-id]
  (when-let [room (state/public-room-state room-id)]
    (str "ROOM_STATE " (pr-str room))))

(defn- legacy-state-line [room-id]
  (when-let [room (state/legacy-room-state room-id)]
    (str "STATE " (pr-str room))))

(defn- send-room-state! [client-id room-id]
  (if (legacy-client? client-id)
    (when-let [line (legacy-state-line room-id)]
      (send-line! client-id line))
    (when-let [line (room-state-line room-id)]
      (send-line! client-id line))))

(defn- broadcast-room-state! [room-id]
  (let [web-line (room-state-line room-id)
        bot-line (legacy-state-line room-id)]
    (doseq [client-id (state/room-member-ids room-id)]
      (if (legacy-client? client-id)
        (when bot-line (send-line! client-id bot-line))
        (when web-line (send-line! client-id web-line))))))

(defn- broadcast-to-room! [room-id line]
  (doseq [client-id (state/room-member-ids room-id)
          :when (not (legacy-client? client-id))]
    (send-line! client-id line)))

(defn- notify-legacy-finish! [room-id status winner]
  (let [line (cond
               (= status :won) (str "WIN " (str/upper-case (name winner)))
               (= status :draw) "DRAW"
               :else nil)]
    (when line
      (doseq [client-id (state/room-member-ids room-id)
              :when (legacy-client? client-id)]
        (send-line! client-id line)))))

(defn- remove-room-bots! [room-id]
  (doseq [member-id (state/room-member-ids room-id)
          :when (legacy-client? member-id)]
    (send-line! member-id "PLAYER_LEFT")
    (state/leave-room! member-id)))

(defn- chat-line [message]
  (str "CHAT "
       (encode-token (:name message)) " "
       (encode-token (:text message))))

(defn- send-chat-history! [client-id room-id]
  (when-not (legacy-client? client-id)
    (when-let [room (state/room-state room-id)]
      (send-lines! client-id
                   (map chat-line (:chat room))))))

(defn- enter-room! [client-id result role]
  (if-not (:success result)
    (do
      (send-error! client-id (:error result))
      true)
    (let [room-id (:room-id result)
          color (:color result)
          color-text (if color
                       (str/upper-case (name color))
                       "-")]
      (send-line! client-id
                  (str "ROOM_JOINED "
                       room-id " "
                       (name role) " "
                       color-text))
      (broadcast-room-state! room-id)
      (send-chat-history! client-id room-id)
      (broadcast-lobby!)
      true)))

(defn- enter-legacy-room! [client-id result]
  (if-not (:success result)
    (do
      (send-error! client-id (:error result))
      true)
    (let [room-id (:room-id result)
          color-text (str/upper-case (name (:color result)))]
      (mark-legacy! client-id)
      (send-line! client-id (str "WELCOME " color-text))
      (broadcast-room-state! room-id)
      (broadcast-lobby!)
      true)))

(defn- parse-column [parts]
  (try
    (Long/parseLong (nth parts 1))
    (catch Exception _ nil)))

(defn- handle-command! [client-id line]
  (let [parts (if (str/blank? line)
                []
                (str/split (str/trim line) #"\s+"))
        command (some-> (first parts) str/upper-case)]
    (cond
      (= command "LIST_ROOMS")
      (do
        (send-room-list! client-id)
        true)

      (= command "CREATE_ROOM")
      (if (= 3 (count parts))
        (let [room-name (decode-token (nth parts 1))
              player-name (decode-token (nth parts 2))]
          (if (and room-name player-name)
            (enter-room! client-id
                         (state/create-room! client-id room-name player-name false)
                         :player)
            (do
              (send-error! client-id "Invalid room or player name")
              true)))
        (do
          (send-error! client-id "Usage: CREATE_ROOM <room-name> <player-name>")
          true))

      (= command "JOIN_ROOM")
      (if (= 3 (count parts))
        (let [player-name (decode-token (nth parts 2))]
          (if player-name
            (enter-room! client-id
                         (state/join-player! (nth parts 1) client-id player-name false)
                         :player)
            (do
              (send-error! client-id "Invalid player name")
              true)))
        (do
          (send-error! client-id "Usage: JOIN_ROOM <room-id> <player-name>")
          true))

      (= command "WATCH_ROOM")
      (if (= 3 (count parts))
        (let [spectator-name (decode-token (nth parts 2))]
          (if spectator-name
            (enter-room! client-id
                         (state/watch-room! (nth parts 1) client-id spectator-name)
                         :spectator)
            (do
              (send-error! client-id "Invalid spectator name")
              true)))
        (do
          (send-error! client-id "Usage: WATCH_ROOM <room-id> <name>")
          true))

      (= command "JOIN_BOT")
      (if (>= (count parts) 3)
        (let [room-id (nth parts 1)
              bot-name (or (decode-token (nth parts 2)) (nth parts 2))]
          (enter-legacy-room! client-id
                              (state/join-player! room-id client-id bot-name true)))
        (do
          (send-error! client-id "Usage: JOIN_BOT <room-id> <bot-name>")
          true))

      (= command "JOIN")
      (let [player-name (str/trim (str/join " " (rest parts)))]
        (if (str/blank? player-name)
          (do
            (send-error! client-id "Enter your name")
            true)
          (enter-legacy-room! client-id
                              (state/join-or-create-room! client-id player-name true))))

      (= command "MOVE")
      (let [result (state/make-player-move!
                     client-id
                     (parse-column parts)
                     game/make-move)]
        (if (:success result)
          (do
            (broadcast-room-state! (:room-id result))
            (notify-legacy-finish! (:room-id result)
                                   (:status result)
                                   (:winner result))
            (broadcast-lobby!)
            true)
          (do
            (send-error! client-id (:error result))
            true)))

      (= command "NEW_GAME")
      (do
        (when-let [membership (state/client-membership client-id)]
          (when (contains? #{:won :draw} (:status (state/room-state (:room-id membership))))
            (remove-room-bots! (:room-id membership))))
        (let [result (state/reset-room! client-id)]
          (if (:success result)
            (do
              (broadcast-room-state! (:room-id result))
              (broadcast-lobby!)
              true)
            (do
              (send-error! client-id (:error result))
              true))))

      (= command "CHAT")
      (let [encoded-text (str/join " " (rest parts))
            text (decode-token encoded-text)
            result (state/add-chat! client-id text)]
        (if (:success result)
          (do
            (broadcast-to-room! (:room-id result)
                                (chat-line (:message result)))
            true)
          (do
            (send-error! client-id (:error result))
            true)))

      (= command "STATE")
      (if-let [membership (state/client-membership client-id)]
        (do
          (send-room-state! client-id (:room-id membership))
          true)
        (do
          (send-error! client-id "Join or watch a room first")
          true))

      (= command "LEAVE_ROOM")
      (let [old-membership (state/client-membership client-id)
            was-player? (= :player (:role old-membership))
            result (state/leave-room! client-id)]
        (send-line! client-id "LEFT_ROOM")
        (when-let [room-id (:room-id result)]
          (when was-player?
            (doseq [member-id (state/room-member-ids room-id)
                    :when (legacy-client? member-id)]
              (send-line! member-id "PLAYER_LEFT")))
          (broadcast-room-state! room-id))
        (broadcast-lobby!)
        true)

      (= command "QUIT")
      (do
        (send-line! client-id "BYE")
        false)

      :else
      (do
        (send-error! client-id "Unknown command")
        true))))

(defn- disconnect-client! [client-id]
  (let [old-membership (state/client-membership client-id)
        was-player? (= :player (:role old-membership))]
    (swap! connections dissoc client-id)
    (let [result (state/leave-room! client-id)]
      (when-let [room-id (:room-id result)]
        (when was-player?
          (doseq [member-id (state/room-member-ids room-id)
                  :when (legacy-client? member-id)]
            (send-line! member-id "PLAYER_LEFT")))
        (broadcast-room-state! room-id))
      (broadcast-lobby!))))

(defn- serve-client [socket]
  (let [client-id (str (UUID/randomUUID))]
    (try
      (let [reader (BufferedReader.
                     (InputStreamReader. (.getInputStream socket) "UTF-8"))
            writer (PrintWriter.
                     (OutputStreamWriter. (.getOutputStream socket) "UTF-8")
                     true)
            connection {:id client-id
                        :socket socket
                        :reader reader
                        :writer writer}]
        (swap! connections assoc client-id connection)
        (try
          (send-line! client-id "CONNECTED")
          (loop []
            (when-let [line (.readLine ^BufferedReader reader)]
              (when (handle-command! client-id line)
                (recur))))
          (catch Exception e
            (println (str "Client connection error: " (.getMessage e))))
          (finally
            (disconnect-client! client-id)
            (try (.close reader) (catch Exception _ nil))
            (try (.close writer) (catch Exception _ nil))
            (try (.close socket) (catch Exception _ nil)))))
      (catch Exception e
        (println (str "Could not open client connection: " (.getMessage e)))
        (try (.close socket) (catch Exception _ nil))))))

(defn start-server []
  (let [server (ServerSocket. port)]
    (reset! server-socket server)
    (println (str "TCP server listening on port " port))
    (try
      (while (not (.isClosed server))
        (try
          (let [socket (.accept server)]
            (future (serve-client socket)))
          (catch SocketException e
            (when-not (.isClosed server)
              (println (str "Accept error: " (.getMessage e)))))))
      (finally
        (reset! server-socket nil)))))

(defn stop-server! []
  (when-let [server @server-socket]
    (try
      (.close server)
      (catch Exception _ nil)))
  (doseq [[_ connection] @connections]
    (try
      (.close ^java.net.Socket (:socket connection))
      (catch Exception _ nil))))