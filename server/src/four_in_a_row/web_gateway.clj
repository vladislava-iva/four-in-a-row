(ns four-in-a-row.web-gateway
  (:require [org.httpkit.server :as http]
            [clojure.string :as str])
  (:import [java.net Socket]
           [java.io BufferedReader File InputStreamReader OutputStreamWriter PrintWriter]
           [java.util.concurrent TimeUnit]))

(def tcp-host "127.0.0.1")
(def tcp-port 5050)
(def ws-port 8080)

(def active-bot (ref {:proc nil :owner nil}))
(def bot-allowed? (ref false))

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
   (let [proc (dosync
                (let [p (:proc @active-bot)]
                  (ref-set active-bot {:proc nil :owner nil})
                  p))]
     (when (kill-proc! proc)
       (println "[GATEWAY] Prolog-бот остановлен")
       true)))
  ([owner-channel]
   (let [proc (dosync
                (if (= (:owner @active-bot) owner-channel)
                  (let [p (:proc @active-bot)]
                    (ref-set active-bot {:proc nil :owner nil})
                    p)
                  nil))]
     (when (kill-proc! proc)
       (println "[GATEWAY] Prolog-бот остановлен")
       true))))

(defn launch-swipl [^File bot-dir bot-name]
  (loop [[exe & more] (swipl-candidates)
         last-err nil]
    (if-not exe
      (throw (or last-err (RuntimeException. "SWI-Prolog (swipl) не найден")))
      (let [cmd [exe "main.pl" bot-name tcp-host (str tcp-port)]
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

(defn spawn-bot! [closed-ref bot-name channel]
  (future
    (try
      (when (stop-bot!)
        (Thread/sleep 250))
      (when (and @bot-allowed? (not @closed-ref))
        (if-let [bot-dir (find-bot-dir)]
          (let [^Process proc (launch-swipl bot-dir bot-name)
                keep? (dosync
                        (if (and @bot-allowed? (not @closed-ref))
                          (do (ref-set active-bot {:proc proc :owner channel})
                              true)
                          false))]
            (if-not keep?
              (kill-proc! proc)
              (do
                (println (str "[GATEWAY] Prolog-бот запущен: " bot-name))
                (with-open [r (BufferedReader.
                                (InputStreamReader. (.getInputStream proc) "UTF-8"))]
                  (loop []
                    (when-let [line (.readLine r)]
                      (println line)
                      (recur)))))))
          (http/send! channel "ERROR Папка bot с main.pl не найдена")))
      (catch Exception e
        (println "[GATEWAY] Ошибка запуска бота:" (.getMessage e))
        (http/send! channel
                    (str "ERROR Не удалось запустить бота: " (.getMessage e)))))))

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
              (stop-bot! channel)
              (try (.close socket) (catch Exception _ nil))))
          (http/on-receive channel
            (fn [message]
              (cond
                (str/starts-with? message "STOP_BOT")
                (do
                  (dosync (ref-set bot-allowed? false))
                  (when (stop-bot!)
                    (Thread/sleep 250)))

                (str/starts-with? message "SPAWN_BOT")
                (let [parts    (str/split (str/trim message) #"\s+" 2)
                      bot-name (or (second parts) "PrologBot")]
                  (dosync (ref-set bot-allowed? true))
                  (spawn-bot! closed? bot-name channel))

                :else
                (.println writer message))))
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