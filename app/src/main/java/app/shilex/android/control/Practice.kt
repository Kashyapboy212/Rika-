package app.shilex.android.control

/**
 * The voice-control practice screen is open and in front. Only then may numbers, label taps and
 * Back reach JARVIS's own app, so the user can practise on real controls; every tap still goes
 * through [ActionGate] (and no tap runs while JARVIS's own Allow card is showing).
 */
object Practice {
    @Volatile var active = false
}
