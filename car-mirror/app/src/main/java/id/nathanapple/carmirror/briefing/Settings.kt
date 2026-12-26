package id.nathanapple.carmirror.briefing

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var url: String
        get() = prefs.getString("url", "")!!
        set(value) = prefs.edit().putString("url", value).apply()
    var token: String
        get() = prefs.getString("token", "")!!
        set(value) = prefs.edit().putString("token", value).apply()
    /** BCP 47 tag of the voice that reads the updates. */
    var language: String
        get() = prefs.getString("language", "en-US")!!
        set(value) = prefs.edit().putString("language", value).apply()

    /** Blocking; throws when the updates can't be read. */
    fun fetch(): List<Update> {
        if (url.isEmpty()) return SAMPLE_UPDATES
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.useCaches = false
            if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
            check(connection.responseCode == 200) { "server answered ${connection.responseCode}" }
            return parseUpdates(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }
}
