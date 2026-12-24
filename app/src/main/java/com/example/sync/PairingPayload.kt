package com.example.sync

import org.json.JSONException
import org.json.JSONObject

/** What the QR code on the PC contains (`QrPayload` on the PC side). */
data class PairingPayload(
    val pcName: String,
    val hosts: List<String>,
    val port: Int,
    val fingerprintHex: String,
    val code: String
) {
    // The code must not end up in a log or a crash report.
    override fun toString() = "PairingPayload(pcName=$pcName, hosts=$hosts, port=$port, code=<redacted>)"

    companion object {
        private val FINGERPRINT = Regex("[0-9a-fA-F]{64}")

        /**
         * Returns null if the text is not a version 1 pairing code. Hosts that are not LAN addresses are
         * left out, possibly all of them: the PC can still be found over mDNS.
         */
        fun parse(json: String): PairingPayload? = try {
            val root = JSONObject(json)
            val hosts = root.getJSONArray("hosts")
            val payload = PairingPayload(
                pcName = root.getString("name"),
                hosts = List(hosts.length()) { hosts.getString(it) }.filter(::isLanAddress),
                port = root.getInt("port"),
                fingerprintHex = root.getString("fp").lowercase(),
                code = root.getString("code")
            )
            payload.takeIf {
                root.getInt("v") == 1 && it.port in 1..65535 &&
                    FINGERPRINT.matches(it.fingerprintHex) && it.code.isNotEmpty()
            }
        } catch (e: JSONException) {
            null
        }
    }
}
