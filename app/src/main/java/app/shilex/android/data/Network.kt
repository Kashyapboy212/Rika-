package app.shilex.android.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Whether the phone has a network that reaches the internet (Wi-Fi or mobile data). */
object Network {
    fun online(context: Context): Boolean = runCatching {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true) // can't tell: let Gemini try, as before

    /** Said when a request needs Gemini and there is no internet. */
    const val OFFLINE_REPLY =
        "There's no internet, so I can only do phone things now: the time, torch, volume, music, alarms and timers."
}
