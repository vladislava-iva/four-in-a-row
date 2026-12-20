
(ns four-in-a-row.state)

;; Начальное состояние игры
(def initial-state
  {:players {}
   :board (vec (repeat 6 (vec (repeat 7 nil))))
   :current-player :red
   :status :waiting
   :winner nil})

;; Общее состояние, доступное всем потокам
(def game-state (ref initial-state))

;; Получить актуальное состояние
(defn get-state []
  @game-state)

;; Зарегистрировать нового игрока
(defn register-player! [player-id player-name]
  (dosync
    (let [state @game-state
          players (:players state)]
      (cond
        (contains? players player-id)
        {:error "Player already registered"}

        (>= (count players) 2)
        {:error "Game is full"}

        :else
        (let [color (if (contains? (set (map :color (vals players))) :red)
                      :yellow
                      :red)
              player {:name player-name
                      :color color}]
          (alter game-state
                 (fn [s]
                   (-> s
                       (assoc-in [:players player-id] player)
                       (assoc :status
                              (if (= (count players) 1)
                                :playing
                                :waiting)))))
          {:success true
           :player player})))))

;; Удалить игрока

(defn remove-player! [player-id]
  (dosync
    (let [current-state @game-state
          existed? (contains? (:players current-state) player-id)]

      (when existed?
        (alter game-state
               (fn [s]
                 (let [players (dissoc (:players s) player-id)
                       active-or-finished? (contains? #{:playing :won :draw}
                                                       (:status s))
                       reset-needed? (and active-or-finished?
                                          (< (count players) 2))
                       players (if reset-needed?
                                 (into {}
                                       (map (fn [[id player]]
                                              [id (assoc player :color :red)])
                                            players))
                                 players)]

                   (if reset-needed?
                     (assoc s
                            :players players
                            :board (vec (repeat 6 (vec (repeat 7 nil))))
                            :current-player :red
                            :status :waiting
                            :winner nil)
                     (assoc s :players players))))))

      existed?)))

;; Сбросить игру
(defn reset-game! []
  (dosync
    (ref-set game-state initial-state)))


;; Выполнить ход игрока через игровую логику
(defn make-player-move! [player-id column game-fn]
  (dosync
    (let [current-state @game-state
          player (get-in current-state [:players player-id])
          color (:color player)]

      (cond
        (nil? player)
        {:success false :error "Player not registered"}

        (not= :playing (:status current-state))
        {:success false :error "Game is not active"}

        (not= color (:current-player current-state))
        {:success false :error "Not your turn"}

        :else
        (let [result (game-fn (:board current-state) column color)]
          (if (:success result)
            (do
              (alter game-state
                     (fn [s]
                       (cond-> (assoc s
                                      :board (:board result)
                                      :status (:status result)
                                      :winner (:winner result))
                         (= :playing (:status result))
                         (assoc :current-player
                                (if (= color :red) :yellow :red)))))
              result)
            result))))))
