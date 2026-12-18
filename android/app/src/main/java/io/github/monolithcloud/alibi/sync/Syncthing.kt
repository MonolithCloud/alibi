package io.github.monolithcloud.alibi.sync

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Where the vault stands with the other devices, as the desktop's
 * SyncthingProvider (src/syncprovider.cpp) works it out: [state] is "off",
 * "running" (Syncthing answers, but there is no key to ask it more), "idle",
 * "syncing", "offline", "unavailable" or "error".
 */
data class SyncStatus(
    val state: String,
    val devices: List<String> = emptyList(),
    val online: List<String> = emptyList(),
    val problem: String = "",
) {
    val trouble get() = state == "error" || state == "unavailable"

    companion object {
        /**
         * The desktop's decision, from the folder's own state, the other
         * devices sharing it and which of them are connected, and whether a
         * connected one still lacks something.
         */
        fun decide(
            folderState: String,
            errors: Int,
            needItems: Int,
            devices: List<String>,
            online: List<String>,
            behind: Boolean,
            error: String = "",
        ): SyncStatus {
            val busy = folderState.startsWith("sync") || folderState == "scanning" || (online.isNotEmpty() && needItems > 0)
            return when {
                folderState == "error" || errors > 0 -> SyncStatus("error", devices, online, error)
                online.isEmpty() -> SyncStatus("offline", devices, online)
                busy || behind -> SyncStatus("syncing", devices, online)
                else -> SyncStatus("idle", devices, online)
            }
        }
    }
}

/**
 * Syncthing-Fork on this phone, through the REST API its web GUI serves on
 * the phone itself. Its API key is in Syncthing-Fork's own settings, where
 * Alibi can't read it: the user copies it into Alibi's. Without one, Alibi
 * can only tell whether Syncthing is running. Blocking: call off the main thread.
 */
class Syncthing(private val address: String = "https://127.0.0.1:8384") {
    private class Refused(message: String) : IOException(message)

    fun status(key: String, vault: File): SyncStatus = try {
        if (key.isBlank()) {
            if (JSONObject(get("/rest/noauth/health", null)).optString("status") == "OK") SyncStatus("running")
            else SyncStatus("unavailable", problem = "Syncthing doesn't answer")
        } else withKey(key, vault)
    } catch (e: Refused) {
        SyncStatus("error", problem = e.message ?: "")
    } catch (e: Exception) {
        SyncStatus("unavailable", problem = "Syncthing isn't running")
    }

    private fun withKey(key: String, vault: File): SyncStatus {
        val me = JSONObject(get("/rest/system/status", key)).optString("myID")
        val home = vault.canonicalFile
        val folders = JSONArray(get("/rest/config/folders", key))
        val folder = (0 until folders.length()).map { folders.getJSONObject(it) }
            .firstOrNull { runCatching { File(it.optString("path")).canonicalFile == home }.getOrDefault(false) }
            ?: return SyncStatus("error", problem = "Syncthing doesn't share ${vault.path}")
        val names = JSONArray(get("/rest/config/devices", key)).let { all ->
            (0 until all.length()).associate { all.getJSONObject(it).let { d -> d.optString("deviceID") to d.optString("name") } }
        }
        val shared = folder.optJSONArray("devices") ?: JSONArray()
        val others = (0 until shared.length()).map { shared.getJSONObject(it).optString("deviceID") }.filter { it != me }
        val id = enc(folder.optString("id"))
        val state = JSONObject(get("/rest/db/status?folder=$id", key))
        val connections = JSONObject(get("/rest/system/connections", key)).optJSONObject("connections") ?: JSONObject()
        fun name(device: String) = names[device]?.ifBlank { null } ?: device.take(7)
        val online = others.filter { connections.optJSONObject(it)?.optBoolean("connected") == true }
        val behind = online.any {
            JSONObject(get("/rest/db/completion?folder=$id&device=${enc(it)}", key)).optDouble("completion", 100.0) < 100.0
        }
        return SyncStatus.decide(
            state.optString("state"),
            state.optInt("errors") + state.optInt("pullErrors"),
            state.optInt("needTotalItems"),
            others.map(::name), online.map(::name), behind,
            state.optString("error"),
        )
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    private fun get(path: String, key: String?): String {
        val connection = URL(address + path).openConnection() as HttpsURLConnection
        // Syncthing signs its GUI's certificate itself; this only ever talks to this phone.
        connection.sslSocketFactory = localTls.socketFactory
        connection.hostnameVerifier = javax.net.ssl.HostnameVerifier { host, _ -> host == "127.0.0.1" || host == "localhost" }
        connection.connectTimeout = 3000
        connection.readTimeout = 5000
        key?.let { connection.setRequestProperty("X-API-Key", it.trim()) }
        try {
            when (connection.responseCode) {
                200 -> return connection.inputStream.bufferedReader().readText()
                401, 403 -> throw Refused("Syncthing doesn't accept the API key")
                else -> throw IOException("Syncthing answered ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        val localTls: SSLContext = SSLContext.getInstance("TLS").apply {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }
    }
}
