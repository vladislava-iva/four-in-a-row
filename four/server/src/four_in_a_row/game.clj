
(ns four-in-a-row.game)

;; Размер игрового поля
(def rows 6)
(def columns 7)

;; Проверка корректности игрового поля
(defn valid-board? [board]
  (and
   (vector? board)
   (= rows (count board))
   (every? vector? board)
   (every? #(= columns (count %)) board)
   (every? #(every? (fn [cell]
                      (contains? #{nil :red :yellow} cell))
                    %)
           board)))

;; Проверка координат
(defn inside-board? [board row column]
  (and
   (<= 0 row)
   (< row (count board))
   (<= 0 column)
   (< column (count (first board)))))

;; Поиск нижней свободной ячейки в столбце
(defn find-drop-row [board column]
  (first
   (filter
    #(nil? (get-in board [% column]))
    (range (dec rows) -1 -1))))

;; Подсчёт последовательных фишек одного цвета
(defn count-in-direction [board row column dr dc color]
  (loop [r (+ row dr)
         c (+ column dc)
         total 0]
    (if (and
         (inside-board? board r c)
         (= color (get-in board [r c])))
      (recur (+ r dr) (+ c dc) (inc total))
      total)))

;; Проверка победы после последнего хода
(defn winning-move? [board row column color]
  (let [directions [[0 1] [1 0] [1 1] [1 -1]]]
    (some
     (fn [[dr dc]]
       (let [forward
             (count-in-direction board row column dr dc color)

             backward
             (count-in-direction board row column (- dr) (- dc) color)]

         (>= (+ 1 forward backward) 4)))
     directions)))

;; Выполнение хода
(defn make-move [board column player-color]
  (cond
    (not (valid-board? board))
    {:success false :error "Invalid board"}

    (not (integer? column))
    {:success false :error "Column must be an integer"}

    (not (<= 1 column columns))
    {:success false :error "Column must be between 1 and 7"}

    (not (contains? #{:red :yellow} player-color))
    {:success false :error "Invalid player color"}

    :else
    (let [column-index (dec column)
          row (find-drop-row board column-index)]

      (if (nil? row)
        {:success false :error "Column is full"}

        (let [updated-board
              (assoc-in board [row column-index] player-color)

              won?
              (winning-move? updated-board row column-index player-color)

              draw?
              (and
               (not won?)
               (every? some? (mapcat identity updated-board)))]

          {:success true
           :board updated-board
           :status (cond
                     won? :won
                     draw? :draw
                     :else :playing)
           :winner (when won? player-color)})))))

