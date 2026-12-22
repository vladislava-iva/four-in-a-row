(ns four-in-a-row.state
  (:require [clojure.string :as str])
  (:import [java.util UUID]))

(def empty-board
  (vec (repeat 6 (vec (repeat 7 nil)))))

(def initial-state
  {:rooms {}
   :memberships {}})

(def game-state (ref initial-state))

(defn get-state []
  @game-state)

(defn room-state [room-id]
  (get-in @game-state [:rooms room-id]))

(defn client-membership [client-id]
  (get-in @game-state [:memberships client-id]))

(defn room-member-ids [room-id]
  (when-let [room (room-state room-id)]
    (vec (concat (keys (:players room))
                 (keys (:spectators room))))))

(defn- valid-text? [text max-length]
  (and (string? text)
       (not (str/blank? text))
       (<= (count text) max-length)
       (not-any? #{\newline \return} text)))

(defn- room-has-bot? [room]
  (boolean (some :bot? (vals (:players room)))))

(defn list-rooms []
  (->> (vals (:rooms @game-state))
       (sort-by (juxt :created-at :id))
       (mapv (fn [room]
               {:id (:id room)
                :name (:name room)
                :status (:status room)
                :player-count (count (:players room))
                :spectator-count (count (:spectators room))
                :has-bot (room-has-bot? room)}))))

(defn public-room-state [room-id]
  (when-let [room (room-state room-id)]
    {:id (:id room)
     :name (:name room)
     :board (:board room)
     :current-player (:current-player room)
     :status (:status room)
     :winner (:winner room)
     :players (->> (vals (:players room))
                   (sort-by (comp str :color))
                   (mapv #(select-keys % [:name :color])))
     :spectators (->> (vals (:spectators room))
                      (mapv #(select-keys % [:name])))
     :player-count (count (:players room))
     :spectator-count (count (:spectators room))
     :has-bot (room-has-bot? room)
     :had-bot (boolean (:had-bot room))}))

(defn legacy-room-state [room-id]
  (when-let [room (room-state room-id)]
    {:players (into {}
                    (map (fn [[id p]]
                           [id (select-keys p [:name :color])]))
                    (:players room))
     :board (:board room)
     :current-player (:current-player room)
     :status (:status room)
     :winner (:winner room)}))

(defn- reset-room-board [room]
  (assoc room
         :board empty-board
         :current-player :red
         :status (if (= 2 (count (:players room))) :playing :waiting)
         :winner nil))

(defn- available-color [players]
  (let [used (set (map :color (vals players)))]
    (first (remove used [:red :yellow]))))

(defn create-room!
  ([client-id room-name player-name]
   (create-room! client-id room-name player-name false))
  ([client-id room-name player-name bot?]
   (let [room-id (str (UUID/randomUUID))
         room-name (some-> room-name str/trim)
         player-name (some-> player-name str/trim)
         now (System/currentTimeMillis)]
     (dosync
       (let [state @game-state]
         (cond
           (get-in state [:memberships client-id])
           {:success false :error "Leave your current room first"}

           (not (valid-text? player-name 24))
           {:success false :error "Player name must contain 1-24 characters"}

           (not (valid-text? room-name 60))
           {:success false :error "Room name must contain 1-60 characters"}

           :else
           (let [room {:id room-id
                       :name room-name
                       :created-at now
                       :players {client-id {:name player-name
                                            :color :red
                                            :bot? (boolean bot?)}}
                       :spectators {}
                       :board empty-board
                       :current-player :red
                       :status :waiting
                       :winner nil
                       :had-bot (boolean bot?)
                       :chat []}]
             (alter game-state
                    (fn [s]
                      (-> s
                          (assoc-in [:rooms room-id] room)
                          (assoc-in [:memberships client-id]
                                    {:room-id room-id :role :player}))))
             {:success true
              :room-id room-id
              :role :player
              :color :red})))))))

(defn join-player!
  ([room-id client-id player-name]
   (join-player! room-id client-id player-name false))
  ([room-id client-id player-name bot?]
   (let [player-name (some-> player-name str/trim)]
     (dosync
       (let [state @game-state
             room (get-in state [:rooms room-id])]
         (cond
           (get-in state [:memberships client-id])
           {:success false :error "Leave your current room first"}

           (nil? room)
           {:success false :error "Room not found"}

           (not (valid-text? player-name 24))
           {:success false :error "Player name must contain 1-24 characters"}

           (>= (count (:players room)) 2)
           {:success false :error "Room is full; watch the game instead"}

           :else
           (let [base-room (if (contains? #{:won :draw} (:status room))
                             (reset-room-board room)
                             room)
                 color (available-color (:players base-room))
                 players (assoc (:players base-room)
                                client-id
                                {:name player-name
                                 :color color
                                 :bot? (boolean bot?)})
                 status (if (= 2 (count players)) :playing :waiting)
                 has-any-bot? (boolean (some :bot? (vals players)))
                 updated-room (assoc base-room
                                     :players players
                                     :current-player :red
                                     :status status
                                     :winner nil
                                     :had-bot has-any-bot?)]
             (alter game-state
                    (fn [s]
                      (-> s
                          (assoc-in [:rooms room-id] updated-room)
                          (assoc-in [:memberships client-id]
                                    {:room-id room-id :role :player}))))
             {:success true
              :room-id room-id
              :role :player
              :color color})))))))

(defn join-or-create-room!
  ([client-id player-name]
   (join-or-create-room! client-id player-name true))
  ([client-id player-name bot?]
   (let [player-name (some-> player-name str/trim)]
     (dosync
       (let [waiting-room (->> (vals (:rooms @game-state))
                               (sort-by (juxt :created-at :id))
                               (filter #(< (count (:players %)) 2))
                               first)]
         (if waiting-room
           (join-player! (:id waiting-room) client-id player-name bot?)
           (create-room! client-id
                         (str "Игра " player-name)
                         player-name
                         bot?)))))))

(defn watch-room! [room-id client-id spectator-name]
  (let [spectator-name (some-> spectator-name str/trim)]
    (dosync
      (let [state @game-state
            room (get-in state [:rooms room-id])]
        (cond
          (get-in state [:memberships client-id])
          {:success false :error "Leave your current room first"}

          (nil? room)
          {:success false :error "Room not found"}

          (not (valid-text? spectator-name 24))
          {:success false :error "Name must contain 1-24 characters"}

          :else
          (let [updated-room (assoc-in room
                                       [:spectators client-id]
                                       {:name spectator-name})]
            (alter game-state
                   (fn [s]
                     (-> s
                         (assoc-in [:rooms room-id] updated-room)
                         (assoc-in [:memberships client-id]
                                   {:room-id room-id :role :spectator}))))
            {:success true
             :room-id room-id
             :role :spectator
             :color nil}))))))

(defn reset-room! [client-id]
  (dosync
    (let [state @game-state
          membership (get-in state [:memberships client-id])
          room-id (:room-id membership)
          room (get-in state [:rooms room-id])]
      (cond
        (nil? membership)
        {:success false :error "Join a room first"}

        (not= :player (:role membership))
        {:success false :error "Only players can restart the game"}

        (nil? room)
        {:success false :error "Room not found"}

        (= :playing (:status room))
        {:success false :error "Game is still in progress"}

        :else
        (let [updated-room (-> (reset-room-board room)
                               (assoc :had-bot (room-has-bot? room)))]
          (alter game-state assoc-in [:rooms room-id] updated-room)
          {:success true :room-id room-id})))))

(defn leave-room! [client-id]
  (dosync
    (let [state @game-state
          membership (get-in state [:memberships client-id])]
      (if-not membership
        {:success true :changed? false :room-id nil}
        (let [room-id (:room-id membership)
              role (:role membership)
              room (get-in state [:rooms room-id])]
          (if-not room
            (do
              (alter game-state update :memberships dissoc client-id)
              {:success true :changed? true :room-id room-id})
            (let [member-key (if (= role :player) :players :spectators)
                  room1 (update room member-key dissoc client-id)
                  reset? (and (= role :player)
                              (= :playing (:status room)))
                  room2 (if reset?
                          (-> (reset-room-board room1)
                              (assoc :had-bot (room-has-bot? room1)))
                          room1)
                  delete? (and (empty? (:players room2))
                               (empty? (:spectators room2)))
                  state1 (update state :memberships dissoc client-id)
                  state2 (if delete?
                           (update state1 :rooms dissoc room-id)
                           (assoc-in state1 [:rooms room-id] room2))]
              (alter game-state (constantly state2))
              {:success true
               :changed? true
               :room-id room-id
               :deleted? delete?
               :room (when-not delete? room2)})))))))

(defn make-player-move! [client-id column game-fn]
  (dosync
    (let [state @game-state
          membership (get-in state [:memberships client-id])
          room-id (:room-id membership)
          room (get-in state [:rooms room-id])
          player (get-in room [:players client-id])
          color (:color player)]
      (cond
        (nil? membership)
        {:success false :error "Join or watch a room first"}

        (not= :player (:role membership))
        {:success false :error "Spectators cannot make moves"}

        (nil? player)
        {:success false :error "Player not registered in this room"}

        (not= :playing (:status room))
        {:success false :error "Game is not active"}

        (not= color (:current-player room))
        {:success false :error "Not your turn"}

        :else
        (let [result (game-fn (:board room) column color)]
          (if-not (:success result)
            result
            (let [updated-room (cond-> (assoc room
                                              :board (:board result)
                                              :status (:status result)
                                              :winner (:winner result))
                                 (= :playing (:status result))
                                 (assoc :current-player
                                        (if (= color :red) :yellow :red)))]
              (alter game-state assoc-in [:rooms room-id] updated-room)
              (assoc result :room-id room-id))))))))

(defn add-chat! [client-id text]
  (let [clean-text (some-> text (str/replace #"[\r\n]+" " ") str/trim)
        timestamp (System/currentTimeMillis)]
    (dosync
      (let [state @game-state
            membership (get-in state [:memberships client-id])
            room-id (:room-id membership)
            room (get-in state [:rooms room-id])
            role (:role membership)
            member-key (if (= role :player) :players :spectators)
            member (get-in room [member-key client-id])]
        (cond
          (nil? membership)
          {:success false :error "Join or watch a room before chatting"}

          (str/blank? clean-text)
          {:success false :error "Chat message cannot be empty"}

          (> (count clean-text) 500)
          {:success false :error "Chat message is too long (max 500 characters)"}

          (nil? member)
          {:success false :error "Room membership not found"}

          :else
          (let [message {:name (:name member)
                         :role role
                         :text clean-text
                         :time timestamp}
                chat (->> (conj (vec (:chat room)) message)
                          (take-last 100)
                          vec)
                updated-room (assoc room :chat chat)]
            (alter game-state assoc-in [:rooms room-id] updated-room)
            {:success true
             :room-id room-id
             :message message}))))))