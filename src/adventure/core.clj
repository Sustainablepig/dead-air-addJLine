(ns adventure.core
  (:require [clojure.string :as str]
            [adventure.world :as world]
            [adventure.save :as save]
            [adventure.parse :as parse]
            [adventure.dispatch :as dispatch]
            [adventure.actions :as actions]
            [adventure.input :as input]))

;; # Dead Air: the start screen and the main REPL.
;;
;; One turn:  prompt -> read -> parse -> respond -> tick -> recur

(def title
  ;; Backslashes are doubled: in a Clojure string \\ prints one \.
  " ____  _____    _    ____        _    ___ ____
|  _ \\| ____|  / \\  |  _ \\      / \\  |_ _|  _ \\
| | | |  _|   / _ \\ | | | |    / _ \\  | || |_) |
| |_| | |___ / ___ \\| |_| |   / ___ \\ | ||  _ <
|____/|_____/_/   \\_\\____/   /_/   \\_\\___|_| \\_\\

          A text adventure in Clojure")

(def story
  "You are locked inside an AM radio station at night.  The door code is hidden in the station's own broadcast: build a superheterodyne receiver, one stage per room, and decode it to get out.

It is all dark and you can barely see, but you know there must be a blueprint hanging somewhere in a building like this, maybe in the hallway.  Then you realise it would be great fun to just explore and figure out the map yourself.")

(def how-to-play
  "How to play: read the text, then type a command and press Enter.
For example: look; n; take antenna-feed; use rf-filter")

(defn pause
  "Wait for Enter, so the player reads one page at a time."
  []
  (println)
  (input/read-line "(press Enter)")
  (println))

(defn choose-mode
  "Ask a new player for the difficulty.  Enter alone picks medium."
  [state]
  (println "Choose a difficulty (change it later with mode):")
  (println "  easy    items are marked [like-this]; hint and todo work")
  (println "  medium  todo works: it says what to do next")
  (println "  hard    no help but the handbook")
  (println "Type easy, medium or hard (Enter for medium).")
  (let [line (str/trim (str/lower-case (or (input/read-line "> ") "")))
        mode (if (str/blank? line) :medium (keyword line))]
    (if (contains? actions/modes mode)
      (do (println (actions/modes mode))
          (assoc-in state [:adventurer :mode] mode))
      (recur state))))

(defn new-game
  "The pages for a new player: story, how to play, commands, difficulty."
  []
  (println)
  (println story)
  (pause)
  (println how-to-play)
  (pause)
  (println actions/help-text)
  (println "help shows this list again any time.")
  (pause)
  (choose-mode world/init-state))

(defn start-state
  "Ask for a save code.  Enter alone starts a new game;
  a bad code asks again."
  []
  (println "Press Enter for a new game, or paste a save code.")
  (let [line (input/read-line "> ")]
    (if (or (nil? line) (str/blank? line))
      (new-game)
      (if-let [state (save/decode line)]
        (do (println "Save loaded.  help shows the commands.")
            state)
        (do (println "That save code doesn't work.")
            (println "Paste it again, or press Enter for a new game.")
            (recur))))))

(defn intro
  "The start screen: the title, then a new game or a saved one.
  Returns the starting state."
  []
  (println title)
  (println)
  (let [state (start-state)]
    (println)
    state))

(defn -main
  "Start the game.  Run with `clojure -M:run`."
  [& args]
  (loop [state (actions/status (actions/start-clock (intro)))]
    (println)
    (let [line (input/read-line "> ")]
      (if (nil? line)
        (save/quit state)
        (let [new-state (dispatch/respond state (parse/canonicalize line))]
          (when-not (:done new-state)
            (recur (update-in new-state [:adventurer :tick] inc)))))))
  ;; In the browser the page closes as soon as the game ends:
  ;; wait, so the last lines (save code, escape message) stay readable.
  (println)
  (input/read-line "Press Enter to close."))
