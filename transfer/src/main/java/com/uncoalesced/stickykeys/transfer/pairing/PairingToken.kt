// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.pairing

import android.util.Base64
import org.json.JSONObject
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class PairingToken(
    val publicKeyBase64: String,
    val ip: String,
    val port: Int,
    val timestamp: Long,
    val authSecret: String? = null,
    /** Wire protocol. 1 was ECDH only; 2 adds ML-KEM-768. */
    val version: Int = VERSION,
) {
    fun toJsonString(): String {
        val json = JSONObject()
        json.put("v", version)
        json.put("pk", publicKeyBase64)
        json.put("ip", ip)
        json.put("port", port)
        json.put("ts", timestamp)
        authSecret?.let { json.put("sec", it) }
        return json.toString()
    }

    companion object {
        const val VERSION = 2

        fun fromJsonString(jsonString: String): PairingToken? =
            try {
                val json = JSONObject(jsonString)
                PairingToken(
                    publicKeyBase64 = json.getString("pk"),
                    ip = json.getString("ip"),
                    port = json.getInt("port"),
                    timestamp = json.getLong("ts"),
                    authSecret = json.optString("sec", "").ifBlank { null },
                    version = json.optInt("v", 1),
                )
            } catch (e: Exception) {
                null
            }

        internal fun computeHmacBase64(
            secretBase64: String,
            message: String,
        ): String {
            val keyBytes = Base64.decode(secretBase64, Base64.NO_WRAP)
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
            val tag = mac.doFinal(message.toByteArray(Charsets.UTF_8))
            return Base64.encodeToString(tag, Base64.NO_WRAP)
        }
    }
}
