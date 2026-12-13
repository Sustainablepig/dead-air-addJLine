(ns adventure.input
  "Typed input.  With a real terminal, JLine gives history (up/down) and
  cursor keys; otherwise (pipes, Calva/nREPL) plain read-line."
  (:import [org.jline.reader LineReader$Option LineReaderBuilder
            EndOfFileException UserInterruptException]
           [org.jline.terminal Terminal TerminalBuilder]))

(def reader
  ;; delay: the terminal is opened on the first read, not when the ns loads.
  (delay
    (try
      (let [terminal (-> (TerminalBuilder/builder)
                         (.provider "exec")   ; via stty: no native code
                         (.dumb true)
                         (.build))]
        (if (#{Terminal/TYPE_DUMB Terminal/TYPE_DUMB_COLOR} (.getType terminal))
          (do (.close terminal) nil)
          (-> (LineReaderBuilder/builder)
              (.terminal terminal)
              (.option LineReader$Option/DISABLE_EVENT_EXPANSION true) ; "!" stays literal
              (.build))))
      (catch Exception _ nil)))) ; can't open JLine: plain read-line, as for dumb

(defn ask
  "Show prompt, read one line.  nil at end of input (Ctrl+D too);
  Ctrl+C exits, as it would without JLine."
  [prompt]
  ;; *in* rebound (nREPL/Calva): its input isn't this JVM's terminal, so don't open JLine.
  (if-let [r (and (identical? *in* (.getRawRoot #'*in*)) @reader)]
    (try (.readLine r prompt)
         (catch EndOfFileException _ nil)
         (catch UserInterruptException _ (System/exit 130))) ; 130 = default SIGINT exit
    (do (print prompt) (flush) (read-line))))
