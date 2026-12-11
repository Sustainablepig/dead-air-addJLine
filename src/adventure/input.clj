(ns adventure.input
  "Typed input.  With a real terminal, JLine gives history (up/down) and
  cursor keys; otherwise (pipes, Calva/nREPL) plain read-line."
  (:refer-clojure :exclude [read-line])
  (:import [org.jline.reader LineReader$Option LineReaderBuilder
            EndOfFileException UserInterruptException]
           [org.jline.terminal Terminal TerminalBuilder]))

(def ^:private reader
  ;; delay: the terminal is opened on the first read, not when the ns loads.
  (delay
    (let [terminal (-> (TerminalBuilder/builder) (.dumb true) (.build))]
      (if (#{Terminal/TYPE_DUMB Terminal/TYPE_DUMB_COLOR} (.getType terminal))
        (do (.close terminal) nil)
        (-> (LineReaderBuilder/builder)
            (.terminal terminal)
            (.option LineReader$Option/DISABLE_EVENT_EXPANSION true) ; "!" stays literal
            (.build))))))

(defn read-line
  "Show prompt, read one line.  nil at end of input; Ctrl+C and Ctrl+D
  count as end of input too."
  [prompt]
  ;; *in* rebound (nREPL/Calva): its input isn't this JVM's terminal, so don't open JLine.
  (if-let [r (and (identical? *in* (.getRawRoot #'*in*)) @reader)]
    (try (.readLine r prompt)
         (catch EndOfFileException _ nil)
         (catch UserInterruptException _ nil))
    (do (print prompt) (flush) (clojure.core/read-line))))
