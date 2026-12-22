(ns four-in-a-row.web-gateway
  (:require [org.httpkit.server :as http]
            [clojure.string :as str])
  (:import [java.net Socket]
           [java.io BufferedReader File InputStreamReader OutputStreamWriter PrintWriter]
           [java.util.concurrent TimeUnit]))

(def tcp-host "127.0.0.1")
(def tcp-port 5050)
(def ws-port 8080)

;; Словарь активных процессов бота по комнатам: {room-id {:proc Process :owner channel}}
(def active-bots (ref {}))

(defn find-bot-dir []
  (first (filter #(and (.exists ^File %)
                       (.exists (File. ^File % "main.pl")))
                 [(File. "../bot")
                  (File. "bot")])))

(defn swipl-candidates []
  (concat
    (when-let [env-path (System/getenv "SWIPL_PATH")]
      [env-path])
    (filter #(.exists (File. ^String %))
            ["C:\\Program Files\\swipl\\bin\\swipl.exe"
             "C:\\Program Files (x86)\\swipl\\bin\\swipl.exe"])
    ["swipl"]))

(defn kill-proc! [^Process proc]
  (when (and proc (.isAlive proc))
    (.destroyForcibly proc)
    (try (.waitFor proc 2 TimeUnit/SECONDS)
         (catch Exception _ nil))
    true))

(defn stop-bot!
  ([]
   (let [procs (dosync
                 (let [ps (map :proc (vals @active-bots))]
                   (ref-set active-bots {})
                   ps))]
     (doseq [p procs]
       (kill-proc! p))))
  ([room-id]
   (let [proc (dosync
                (let [p (get-in @active-bots [room-id :proc])]
                  (alter active-bots dissoc room-id)
                  p))]
     (when (kill-proc! proc)
       (println (str "[GATEWAY] Бот остановлен в комнате " room-id))
       true))))

(defn stop-owner-bots! [owner-channel]
  (let [procs (dosync
                (let [owned (filter (fn [[_ v]] (= (:owner v) owner-channel))
                                    @active-bots)]
                  (doseq [[rid _] owned]
                    (alter active-bots dissoc rid))
                  (map (comp :proc second) owned)))]
    (doseq [p procs]
      (kill-proc! p))))

(defn launch-swipl [^File bot-dir bot-name room-id]
  (loop [[exe & more] (swipl-candidates)
         last-err nil]
    (if-not exe
      (throw (or last-err (RuntimeException. "SWI-Prolog (swipl) не найден")))
      (let [cmd (if room-id
                  [exe "main.pl" bot-name tcp-host (str tcp-port) room-id]
                  [exe "main.pl" bot-name tcp-host (str tcp-port)])
            pb  (ProcessBuilder. ^java.util.List cmd)]
        (.directory pb bot-dir)
        (.redirectErrorStream pb true)
        (doto (.environment pb)
          (.put "LANG" "en_US.UTF-8")
          (.put "LC_ALL" "en_US.UTF-8"))
        (let [res (try {:ok (.start pb)}
                       (catch Exception e {:err e}))]
          (if-let [proc (:ok res)]
            proc
            (recur more (:err res))))))))

(defn run-bot-process! [closed-ref room-id bot-name channel]
  (try
    (when (stop-bot! room-id)
      (Thread/sleep 150))
    (when-not @closed-ref
      (if-let [bot-dir (find-bot-dir)]
        (let [^Process proc (launch-swipl bot-dir bot-name room-id)
              keep? (dosync
                      (if (not @closed-ref)
                        (do (alter active-bots assoc room-id {:proc proc :owner channel})
                            true)
                        false))]
          (if-not keep?
            (kill-proc! proc)
            (try
              (println (str "[GATEWAY] Prolog-бот " bot-name " запущен в комнате " room-id))
              (with-open [r (BufferedReader.
                              (InputStreamReader. (.getInputStream proc) "UTF-8"))]
                (loop []
                  (when-let [line (.readLine r)]
                    (println (str "[" (subs (str room-id) 0 (min 6 (count (str room-id)))) "] " line))
                    (recur))))
              (finally
                (dosync
                  (when (= proc (get-in @active-bots [room-id :proc]))
                    (alter active-bots dissoc room-id)))))))
        (http/send! channel "ERROR Папка bot с main.pl не найдена")))
    (catch Exception e
      (println "[GATEWAY] Ошибка запуска бота:" (.getMessage e))
      (http/send! channel
                  (str "ERROR Не удалось запустить бота: " (.getMessage e))))))

(defn websocket-handler [request]
  (http/with-channel request channel
    (let [closed? (ref false)]
      (try
        (let [socket (Socket. tcp-host tcp-port)
              reader (BufferedReader.
                       (InputStreamReader. (.getInputStream socket) "UTF-8"))
              writer (PrintWriter.
                       (OutputStreamWriter. (.getOutputStream socket) "UTF-8")
                       true)]
          (http/on-close channel
            (fn [_]
              (dosync (ref-set closed? true))
              (stop-owner-bots! channel)
              (try (.close socket) (catch Exception _ nil))))
          (http/on-receive channel
            (fn [message]
              (let [trimmed (str/trim message)
                    parts   (str/split trimmed #"\s+")]
                (cond
                  (= "SPAWN_BOT" (first parts))
                  (let [room-id  (second parts)
                        bot-name (nth parts 2 "PrologBot")]
                    (when room-id
                      (future (run-bot-process! closed? room-id bot-name channel))))

                  (= "STOP_BOT" (first parts))
                  (when-let [room-id (second parts)]
                    (stop-bot! room-id))

                  (= "RESTART_BOT_GAME" (first parts))
                  (let [room-id  (second parts)
                        bot-name (nth parts 2 "PrologBot")]
                    (when room-id
                      (future
                        (when (stop-bot! room-id)
                          (Thread/sleep 150))
                        (locking writer
                          (.println writer "NEW_GAME")
                          (.flush writer))
                        (Thread/sleep 120)
                        (run-bot-process! closed? room-id bot-name channel))))

                  :else
                  (locking writer
                    (.println writer message)
                    (.flush writer))))))
          (future
            (try
              (loop []
                (when-let [line (.readLine reader)]
                  (http/send! channel line)
                  (recur)))
              (catch Exception _
                nil)
              (finally
                (try (.close socket) (catch Exception _ nil))))))
        (catch Exception e
          (http/send! channel (str "ERROR " (.getMessage e)))
          (http/close channel))))))

(defn -main [& args]
  (.addShutdownHook (Runtime/getRuntime)
                    (Thread. ^Runnable (fn [] (stop-bot!))))
  (http/run-server websocket-handler {:port ws-port})
  (println (str "WebSocket gateway started on port " ws-port)))