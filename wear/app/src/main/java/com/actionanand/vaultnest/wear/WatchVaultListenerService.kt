package com.actionanand.vaultnest.wear

import android.util.Base64
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import org.json.JSONObject

class WatchVaultListenerService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.data.size > WatchProtocol.MAX_MESSAGE_BYTES) return
        runCatching {
            val repository = WatchVaultRepository.getInstance(applicationContext)
            val nodeId = event.sourceNodeId
            when (event.path) {
                WatchProtocol.PAIR_REQUEST -> respond(
                    nodeId, WatchProtocol.PAIR_PUBLIC_KEY, pair(repository, nodeId, event.data),
                )
                WatchProtocol.SYNC, WatchProtocol.CLEAR -> respond(
                    nodeId, WatchProtocol.ACK, applyOperation(repository, nodeId, event.path, event.data),
                )
            }
        }
    }

    private fun respond(nodeId: String, path: String, response: JSONObject) {
        Wearable.getMessageClient(this).sendMessage(nodeId, path, response.toString().encodeToByteArray())
    }

    private fun pair(repository: WatchVaultRepository, nodeId: String, bytes: ByteArray): JSONObject {
        require(bytes.size <= WatchProtocol.MAX_PAIR_BYTES)
        val request = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
        val requestId = WatchWirePayload.requestId(request)
        val publicKey = Base64.decode(request.getString("publicKey"), Base64.NO_WRAP)
        val watchKey = repository.ownTransportPublicKey()
        repository.storePhonePublicKey(nodeId, publicKey)
        return response(requestId)
            .put("publicKey", Base64.encodeToString(watchKey.encoded, Base64.NO_WRAP))
    }

    private fun applyOperation(
        repository: WatchVaultRepository,
        nodeId: String,
        path: String,
        bytes: ByteArray,
    ): JSONObject {
        val plaintext = repository.decryptTransport(path, nodeId, bytes)
        val payload = JSONObject(plaintext.decodeToString(throwOnInvalidSequence = true))
        val requestId = WatchWirePayload.requestId(payload)
        return runCatching {
            if (path == WatchProtocol.CLEAR) {
                repository.clearPhoneEntries()
                acknowledgement(requestId, "cleared", 0)
            } else {
                val entries = WatchWirePayload.entries(payload, BuildConfig.WATCH_VAULT_MAX_ENTRIES)
                repository.applyPhoneSnapshot(entries, payload.get("pinRequired") as Boolean)
                acknowledgement(requestId, "synced", entries.size)
            }
        }.getOrElse { acknowledgement(requestId, "rejected", 0) }
    }

    private fun acknowledgement(requestId: String, status: String, count: Int): JSONObject =
        response(requestId).put("status", status).put("count", count)

    private fun response(requestId: String): JSONObject =
        JSONObject().put("version", WatchProtocol.VERSION).put("requestId", requestId)
}
