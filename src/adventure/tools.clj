(ns adventure.tools
  (:require [clojure.string :as str]
            [clojure.core.match :refer [match]]
            [adventure.world :as world]
            [adventure.parse :as parse]
            [adventure.actions :as actions :refer [has? in-room?]]
            [adventure.save :as save]
            [adventure.input :as input]))

;; # Tools: each tool has its own small REPL.
;;
;; `use tuner` (in the main REPL) calls use-item, which starts tool-loop:
;;
;;   main REPL                       tool REPL
;;   > use tuner  -> use-item -> tool-loop
;;                                   tuner> lo 1455
;;                                   tuner> back     -> returns the state
;;   > (main loop continues with that state)
;;
;; - The main loop only sees ONE command (`use tuner`), so using a tool
;;   counts as one move (:tick + 1), however many commands are typed inside.
;; - Inside, only the tool's own commands and `back` work.  `quit` counts
;;   as `back`, so it never ends the game by accident.
;; - A tool without :usage (diode, mixer) has no knobs: `use` acts at once.
;;
;; Each instrument adds the next signal to the inventory; the inputs stay:
;;
;;   antenna-feed -> filtered-feed -> if-signal -> clean-if     (floor 1, analog)
;;              rf-filter        tuner       if-filter
;;
;;   clean-if -> rectified-if -> message                (envelope path, analog)
;;          diode          rc-filter
;;   clean-if + carrier-copy -> mixed-signal -> message  (coherent path, analog)
;;            (oscillator)  mixer          low-pass
;;   clean-if -> samples -> message                      (digital path)
;;            adc      computer
;;
;; A wrong setting explains why and changes nothing.  Running an instrument
;; again overwrites its output, so a bad band is never a dead end.

;; ## Helpers

(defn add-signal
  "Put the new signal in the inventory.  The inventory is a set, so making it
  again changes nothing here: only its data (like :band) is overwritten."
  [state signal]
  (println (str "You now carry the " (name signal) "."))
  (update-in state [:adventurer :inventory] conj signal))

(defn number
  "A typed word as a number: :1455 -> 1455, :abc -> nil, nil -> nil."
  [word]
  (some-> word name parse-long))

(defn wrong-input
  "Say which signal this tool takes, and where the player should go instead."
  [state input]
  (println (str "This takes the " (name input) "."))
  (println (actions/next-step state))
  state)

;; ## Keypad and handbook

(defn keypad-respond
  "keypad> 4721  -- the right code, while holding the message, wins."
  [state command]
  (let [moves (get-in state [:adventurer :tick])]
    (cond
      (not= command [:4721])
      (do (println "Wrong code. Stop guessing around, you are not that lucky.")
          state)

      (not (has? state :message))
      (do (println "The display flashes: VERIFY SIGNAL.")
          (println "The lock wants the decoded message in your hand.")
          state)

      :else
      (do (println "The lock clicks. You step out into the night.")
          (println (str "*** You escaped in " moves " moves and "
                        (actions/format-time (actions/total-seconds state))
                        ". ***"))
          (assoc state :done true)))))

(defn handbook-respond
  "handbook> mixing    -- print that topic's page.
  handbook> contents  -- list the topics."
  [state command]
  (let [page   (get (into {} world/handbook-pages) (first command))
        topics (str/join ", " (map (comp name first) world/handbook-pages))]
    (cond
      (= command [:contents]) (println (str "Topics: " topics))
      page                    (println page)
      :else                   (do (println "No such page.")
                                  (println (str "Topics: " topics))))
    state))

;; ## [1] RF filter: antenna-feed -> filtered-feed

(defn set-band
  "Pass lo..hi kHz.  Must keep the whole station (980-1020).  Letting the
  1910 kHz image through is allowed here; the tuner catches it."
  [state lo hi]
  (cond
    (or (nil? lo) (nil? hi))
    (do (println "Two numbers in kHz. Try: band 900 1100")
        state)

    (not (has? state :antenna-feed))
    (wrong-input state :antenna-feed)

    (>= lo hi)
    (do (println "The low edge must be below the high edge.")
        state)

    (not (<= lo 1000 hi))
    (do (println "Your station at 1000 kHz is outside the band. Only hiss gets through.")
        state)

    (or (> lo 980) (< hi 1020))
    (do (println "Your station's edges are cut off: it is wider than your band.")
        (println "Look at the antenna-feed's spectrum in the scope room.")
        state)

    :else
    (do (println (str "The hiss drops. The filter passes " lo " to " hi " kHz."))
        (-> state
            (add-signal :filtered-feed)
            (assoc-in [:items :filtered-feed :band] [lo hi])))))

(defn rf-filter-respond
  "rf-filter> band 950 1050"
  [state command]
  (match command
    [:band lo hi] (set-band state (number lo) (number hi))
    :else         (do (println "The filter takes: band <low kHz> <high kHz>")
                      state)))

;; ## [2] Tuner: filtered-feed -> if-signal

(defn explain-lo
  "Print why a wrong LO setting (in kHz) does not land the 1000 kHz station
  on the 455 kHz IF."
  [lo]
  (let [sum  (+ lo 1000)
        diff (abs (- lo 1000))]
    (cond
      (= lo 1000)
      (do (println "The LO equals the station.")
          (println "It mixes down to 0 kHz, not to the IF."))

      (= lo 455)
      (do (println "455 is the IF itself.")
          (println "The LO has to sit 455 kHz away from the station."))

      :else
      (do (println (str "The station lands at " sum " kHz and " diff " kHz."))
          (println "Neither is the 455 kHz IF.")))))

(defn set-lo
  "Set the oscillator to lo kHz.  The right value turns the filtered-feed
  into an if-signal, unless the RF band let the 1910 kHz image in."
  [state lo]
  (let [[_ hi] (get-in state [:items :filtered-feed :band])]
    (cond
      (nil? lo)
      (do (println "The dial is marked in kHz. Try: lo 1000")
          state)

      (not (has? state :filtered-feed))
      (wrong-input state :filtered-feed)

      (contains? #{1395 485} lo)
      (do (println "Polka music! You tuned in the 940 kHz neighbor.")
          (println "Which station should land on 455 kHz?")
          state)

      (contains? #{1515 605} lo)
      (do (println "A late-night talk show: the 1060 kHz neighbor.")
          (println "Which station should land on 455 kHz?")
          state)

      (and (= lo 1455) (>= hi 1910))
      (do (println "Your station is there, but a beacon screams on top of it.")
          (println "1910 kHz also lands on 455: mixing can't tell f_LO - f from f - f_LO.")
          (println "That is the image. Your RF band let it through; it must go before the mixer.")
          (println "Narrow the band at the rf-filter and tune again.")
          state)

      (contains? #{1455 545} lo)              ; 1000 + 455 or 1000 - 455
      (do (println "A clear signal appears at 455 kHz.")
          (add-signal state :if-signal))

      :else
      (do (explain-lo lo)
          state))))

(defn tuner-respond
  "tuner> lo 1455"
  [state command]
  (match command
    [:lo n] (set-lo state (number n))
    :else   (do (println "The tuner takes: lo <kHz>")
                state)))

;; ## [3] IF filter: if-signal -> clean-if

(defn set-width
  "Bandwidth in kHz around 455.  The station needs 40; neighbors enter above 80."
  [state width]
  (cond
    (nil? width)
    (do (println "One number in kHz. Try: width 200")
        state)

    (not (has? state :if-signal))
    (wrong-input state :if-signal)

    (< width 40)
    (do (println "Too narrow: the edges of the message are cut off, the picture blurs.")
        (println "How wide is your station? Look at its spectrum.")
        state)

    (> width 80)
    (do (println "Too wide: talk-show chatter leaks in from a neighbor.")
        (println "How far away are the neighbors? Look at the spectrum.")
        state)

    :else
    (do (println "Only your station is left.")
        (add-signal state :clean-if))))

(defn if-filter-respond
  "if-filter> width 60"
  [state command]
  (match command
    [:width w] (set-width state (number w))
    :else      (do (println "The filter takes: width <kHz>")
                   state)))

;; ## Scope: shows any carried signal (room 8)

(defn show
  "Print the predrawn time- or frequency-domain view of a carried signal."
  [state view signal]
  (let [drawing (get-in world/scope-views [signal view])
        domain  (if (= view :wave) "time domain" "frequency domain")]
    (cond
      (not (has? state signal)) (println "You aren't carrying that.")
      (nil? drawing)            (println "That isn't a signal.")
      :else                     (do (println (str (name signal) " (" domain ")"))
                                    (println drawing)))
    state))

(defn scope-respond
  "scope> time message  /  scope> freq antenna-feed"
  [state command]
  (match command
    [:time s] (show state :wave s)
    [:freq s] (show state :spectrum s)
    :else     (do (println "The scope takes: time <signal> or freq <signal>")
                  state)))

;; ## [4a] Envelope path: clean-if -> rectified-if -> message

(defn diode-respond
  "No knobs: rectify the clean-if."
  [state _]
  (if (has? state :clean-if)
    (do (println "Only the positive half gets through.")
        (add-signal state :rectified-if))
    (wrong-input state :clean-if)))

(defn set-rc
  "Time constant in microseconds: 1/455 kHz (about 2) << RC << 1/20 kHz (50)."
  [state rc]
  (cond
    (nil? rc)
    (do (println "One number in microseconds. Try: rc 1")
        state)

    (not (has? state :rectified-if))
    (wrong-input state :rectified-if)

    (< rc 5)
    (do (println "Too fast: the capacitor follows every carrier wiggle.")
        (println "The output is still a fast blur.")
        state)

    (> rc 25)
    (do (println "Too slow: the capacitor can't drain in time to follow the message.")
        (println "The steps smear together.")
        state)

    :else
    (do (println "The output traces the outline of the signal.")
        (add-signal state :message))))

(defn rc-filter-respond
  "rc-filter> rc 10"
  [state command]
  (match command
    [:rc n] (set-rc state (number n))
    :else   (do (println "The filter takes: rc <microseconds>")
                state)))

;; ## [4b] Coherent path: oscillator, mixer, low-pass

(defn set-osc
  "Make a carrier-copy at f kHz and phase degrees.  Needs 455 and about 0."
  [state f phase]
  (let [phi (mod phase 360)
        c   (Math/cos (Math/toRadians phi))]
    (cond
      (= f 1000)
      (do (println "Your station isn't at 1000 kHz anymore. Where did the tuner put it?")
          state)

      (not= f 455)
      (do (println (str "The copy drifts against the carrier: the output wobbles at "
                        (abs (- f 455)) " kHz."))
          (println "The copy must sit at exactly the carrier's frequency.")
          state)

      (< (abs c) 0.2)
      (do (println "Silence. The copy is out of step: cos(90) = 0.")
          (println "What phase lines them up?")
          state)

      (< c -0.9)
      (do (println "The output comes out upside down: cos(180) = -1.")
          state)

      (< c 0.9)
      (do (println (str "Weak: only cos(" phi ") = " (format "%.2f" c) " of the signal gets through."))
          (println "Line the phases up.")
          state)

      :else
      (do (println "A steady copy of the carrier, in step with it.")
          (add-signal state :carrier-copy)))))

(defn oscillator-respond
  "oscillator> osc 455 0"
  [state command]
  (match command
    [:osc f p] (let [f (number f)
                     p (number p)]
                 (if (and f p)
                   (set-osc state f p)
                   (do (println "Two numbers: frequency in kHz, phase in degrees.")
                       state)))
    :else      (do (println "The oscillator takes: osc <kHz> <phase degrees>")
                   state)))

(defn mixer-respond
  "No knobs: multiply the clean-if by the carrier-copy."
  [state _]
  (cond
    (not (has? state :clean-if))
    (wrong-input state :clean-if)

    (not (has? state :carrier-copy))
    (do (println "One input is empty. The mixer needs the carrier-copy too.")
        (println "Make it in the oscillator room, west of here.")
        state)

    :else
    (do (println "The two signals multiply.")
        (add-signal state :mixed-signal))))

(defn set-cutoff
  "Cutoff in kHz: keep the message (below 20), remove the leftover at 910."
  [state cutoff]
  (cond
    (nil? cutoff)
    (do (println "One number in kHz. Try: cutoff 1000")
        state)

    (not (has? state :mixed-signal))
    (wrong-input state :mixed-signal)

    (< cutoff 20)
    (do (println "Too low: the message itself is cut, the steps blur.")
        state)

    (>= cutoff 910)
    (do (println "A high whine remains: the leftover at twice the IF (intermediate frequency) gets through.")
        state)

    :else
    (do (println "The leftover is gone; only the slow message is left.")
        (add-signal state :message))))

(defn low-pass-respond
  "low-pass> cutoff 100"
  [state command]
  (match command
    [:cutoff n] (set-cutoff state (number n))
    :else       (do (println "The filter takes: cutoff <kHz>")
                    state)))

;; ## [4c] Digital path: clean-if -> samples -> message

(def if-band
  "Where the clean-if sits: 455 +- 20 kHz."
  [435 475])

(defn bandpass-ok?
  "Bandpass sampling: a rate below 2 x hi still works if the whole band fits
  in one Nyquist zone:  2 hi / n <= fs <= 2 lo / (n - 1)  for some n >= 2."
  [lo hi fs]
  (some (fn [n] (<= (/ (* 2 hi) n) fs (/ (* 2 lo) (dec n))))
        (range 2 (inc (quot hi (- hi lo))))))

(defn sample
  "Sample the clean-if at rate kHz for window microseconds."
  [state rate window]
  (let [[lo hi] if-band]
    (cond
      (or (nil? rate) (nil? window))
      (do (println "Two numbers: sample rate in kHz, window in microseconds. Try: sample 100 100")
          state)

      (not (has? state :clean-if))
      (wrong-input state :clean-if)

      (< rate 100)
      (do (println "Garbage. You are sampling the carrier, not the slow message:")
          (println "the highest frequency here is near the IF (intermediate frequency), not a few kHz.")
          state)

      (not (or (> rate (* 2 hi)) (bandpass-ok? lo hi rate)))
      (do (println (str "Aliasing: everything above fs/2 = " (/ rate 2.0) " kHz folds back on top of your station."))
          (println (str "The highest frequency reaching the adc is " hi " kHz, the top edge of the clean-if."))
          state)

      (< window 333)
      (do (println "Partial capture: only part of the picture.")
          (println "The message repeats every 333 microseconds; capture at least one cycle.")
          state)

      :else
      (do (if (> rate (* 2 hi))
            (println "A clean capture.")
            (println "A clean capture, below 2 x f_max: bandpass sampling! The band fit in one Nyquist zone. Expert work."))
          (add-signal state :samples)))))

(defn adc-respond
  "adc> sample 1000 400"
  [state command]
  (match command
    [:sample rate window] (sample state (number rate) (number window))
    :else                 (do (println "The adc takes: sample <rate kHz> <window microseconds>")
                              state)))

(defn computer-respond
  "No knobs: the program demodulates the samples."
  [state _]
  (if (has? state :samples)
    (do (println "The program finds the carrier in the samples.")
        (println "It takes |x| of every sample and averages out the carrier: a digital envelope detector.")
        (add-signal state :message))
    (wrong-input state :samples)))

;; ## The tool REPL

(defn tool-respond
  "Send a command typed inside a tool's REPL to that tool's respond
  function.  Returns the new state."
  [state tool command]
  (case tool
    :keypad     (keypad-respond state command)
    :handbook   (handbook-respond state command)
    :rf-filter  (rf-filter-respond state command)
    :adc        (adc-respond state command)
    :tuner      (tuner-respond state command)
    :if-filter  (if-filter-respond state command)
    :scope      (scope-respond state command)
    :diode      (diode-respond state command)
    :rc-filter  (rc-filter-respond state command)
    :oscillator (oscillator-respond state command)
    :mixer      (mixer-respond state command)
    :low-pass   (low-pass-respond state command)
    :computer   (computer-respond state command)
    (do (println "Nothing happens.")
        state)))

(defn tool-loop
  "The tool's REPL.  Runs until `back` (or `quit`, same thing) or end of
  input, then returns the state to whoever called it."
  [state tool]
  (loop [state state]
    (let [line (input/read-line (str (name tool) "> "))]
      (if (nil? line)
        (save/quit state)
        (let [command (parse/canonicalize line)]
          (if (#{[:back] [:quit]} command)        ; quit = back inside a tool
            state
            (let [new-state (tool-respond state tool command)]
              (if (:done new-state)                 ; the keypad won the game
                new-state
                (recur new-state)))))))))

(defn use-item
  "If item is a tool the player can use here, run it and return the new
  state.  Anything else is examined; if it isn't here, say so."
  [state item]
  (let [here?     (in-room? state item)
        carrying? (has? state item)
        {:keys [tool carry usage]} (get-in state [:items item])]
    (cond
      (not (or here? carrying?))
      (do (println "You don't see that here.")
          state)

      (not tool)
      (actions/examine state item)

      (and carry (not carrying?))
      (do (println "Pick it up first.")
          state)

      (nil? usage)                      ; no knobs: act at once
      (tool-respond state item [])

      :else
      (do (println usage)
          (println "(back or quit to leave)")
          (tool-loop state item)))))
