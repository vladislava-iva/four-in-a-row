(ns four-in-a-row.web-gateway
  (:require [org.httpkit.server :as http]
            [clojure.string :as str])
  (:import [java.net Socket]
           [java.io BufferedReader File InputStreamReader PrintWriter]))

(def tcp-host "127.0.0.1")
(def tcp-port 5050)
(def ws-port 8080)

(defn find-bot-dir []
  (first (filter #(and (.exists ^File %)
                       (.exists (File. ^File % "main.pl")))
                 [(File. "../bot")
                  (File. "bot")])))

(defn swipl-candidates []
  (concat
    (when-let [env-path (System/getenv "SWIPL_PATH")]
      [env-path])
    ["swipl"
     "C:\\Program Files\\swipl\\bin\\swipl.exe"
     "C:\\Program Files (x86)\\swipl\\bin\\swipl.exe"]))

(defn stop-bot! [bot-proc-ref]
  (when-let [^Process proc (dosync
                             (let [p @bot-proc-ref]
                               (ref-set bot-proc-ref nil)
                               p))]
    (when (.isAlive proc)
      (.destroyForcibly proc)
      (try (.waitFor proc) (catch Exception _ nil))
      true)))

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
        (let [res (try
                    {:ok (.start pb)}
                    (catch Exception e
                      {:err e}))]
          (if-let [proc (:ok res)]
            proc
            (recur more (:err res))))))))

(defn spawn-bot! [bot-proc-ref closed-ref bot-name channel]
  (future
    (try
      (when (stop-bot! bot-proc-ref)
        (Thread/sleep 250))
      (when-not @closed-ref
        (if-let [bot-dir (find-bot-dir)]
          (let [^Process proc (launch-swipl bot-dir bot-name)]
            (dosync (ref-set bot-proc-ref proc))
            (if @closed-ref
              (stop-bot! bot-proc-ref)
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
    (let [bot-proc (ref nil)
          closed?  (ref false)]
      (try
        (let [socket (Socket. tcp-host tcp-port)
              reader (BufferedReader.
                      (InputStreamReader.
                       (.getInputStream socket) "UTF-8"))
              writer (PrintWriter.
                      (.getOutputStream socket) true)]
          (http/on-close channel
            (fn [_]
              (dosync (ref-set closed? true))
              (stop-bot! bot-proc)
              (.close socket)))
          (http/on-receive channel
            (fn [message]
              (if (str/starts-with? message "SPAWN_BOT")
                (let [parts    (str/split (str/trim message) #"\s+" 2)
                      bot-name (or (second parts) "PrologBot")]
                  (spawn-bot! bot-proc closed? bot-name channel))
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
                (.close socket)))))
        (catch Exception e
          (http/send! channel
                      (str "ERROR " (.getMessage e)))
          (http/close channel))))))

(defn -main [& args]
  (http/run-server websocket-handler {:port ws-port})
  (println (str "WebSocket gateway started on port " ws-port)))