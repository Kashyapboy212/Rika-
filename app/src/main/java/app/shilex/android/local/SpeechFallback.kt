package app.shilex.android.local

/** Which language to ask the phone's recogniser for, stepping down past ones it refused. Pure. */
object SpeechFallback {
    /**
     * Offline first (nothing sent): [wanted], then Indian English, which writes Hindi commands as
     * Hinglish ("peeche jao"). Online versions only if the user allows the phone's speech
     * service ([kind] "network"); on the test phone its online Hindi returned no match at all.
     */
    fun choose(wanted: String, kind: String, refused: Set<Pair<String, Boolean>>): Pair<String, Boolean> {
        val online = kind == "network"
        val order = buildList {
            add(wanted to true)
            add(FALLBACK to true)
            if (online) add(wanted to false)
            if (online) add(FALLBACK to false)
        }.distinct()
        return order.firstOrNull { it !in refused } ?: order.last()
    }

    const val FALLBACK = "en-IN"
}
