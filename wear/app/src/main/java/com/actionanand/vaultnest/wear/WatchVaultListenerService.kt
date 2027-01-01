package com.actionanand.vaultnest.wear

import android.util.Base64
import android.util.Log
import com.google.android.gms.common.api.ApiException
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
                WatchProtocol.PAIR_REQUEST -> {
                    trace("pair_request_received")
                    respond(nodeId, WatchProtocol.PAIR_PUBLIC_KEY, pair(repository, nodeId, event.data))
                }
                WatchProtocol.SYNC, WatchProtocol.CLEAR -> {
                    trace("snapshot_received bytes=${event.data.size}")
                    respond(nodeId, WatchProtocol.ACK, applyOperation(repository, nodeId, event.path, event.data))
                }
            }
        }.onFailure { traceFailure("message_rejected", it) }
    }

    private fun respond(nodeId: String, path: String, response: JSONObject) {
        val stage = if (path == WatchProtocol.ACK) "acknowledgement" else "pair_response"
        Wearable.getMessageClient(this).sendMessage(nodeId, path, response.toString().encodeToByteArray())
            .addOnSuccessListener { trace("${stage}_queued") }
            .addOnFailureListener { traceFailure("${stage}_send", it) }
    }

    private fun pair(repository: WatchVaultRepository, nodeId: String, bytes: ByteArray): JSONObject {
        require(bytes.size <= WatchProtocol.MAX_PAIR_BYTES)
        val request = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
        val requestId = WatchWirePayload.requestId(request)
        val publicKey = Base64.decode(request.getString("publicKey"), Base64.NO_WRAP)
        val watchKey = repository.ownTransportPublicKey()
        repository.storePhonePublicKey(nodeId, publicKey)
        trace("pair_keys_ready")
        return response(requestId)
            .put("publicKey", Base64.encodeToString(watchKey.encoded, Base64.NO_WRAP))
            .put("lastSequence", repository.lastPhoneSequence())
    }

    private fun applyOperation(
        repository: WatchVaultRepository,
        nodeId: String,
        path: String,
        bytes: ByteArray,
    ): JSONObject {
        val plaintext = repository.decryptTransport(path, nodeId, bytes)
        trace("snapshot_decrypted")
        val payload = JSONObject(plaintext.decodeToString(throwOnInvalidSequence = true))
        val requestId = WatchWirePayload.requestId(payload)
        val sequence = WatchWirePayload.sequence(payload)
        return runCatching {
            val clearing = path == WatchProtocol.CLEAR
            val entries = if (clearing) null else WatchWirePayload.entries(payload, BuildConfig.WATCH_VAULT_MAX_ENTRIES)
            val pinRequired = clearing || payload.get("pinRequired") as Boolean
            val count = entries?.size ?: 0
            when (repository.applyOrderedPhoneSnapshot(sequence, nodeId, requestId, bytes, entries, pinRequired)) {
                WatchSnapshotResult.STALE -> {
                    trace("snapshot_stale")
                    acknowledgement(requestId, sequence, "stale", 0)
                }
                WatchSnapshotResult.APPLIED, WatchSnapshotResult.ALREADY_APPLIED -> {
                    trace("snapshot_persistence_confirmed count=$count")
                    acknowledgement(requestId, sequence, if (clearing) "cleared" else "synced", count)
                }
            }
        }.getOrElse {
            traceFailure("snapshot_persist", it)
            acknowledgement(requestId, sequence, "rejected", 0)
        }
    }

    private fun acknowledgement(requestId: String, sequence: Long, status: String, count: Int): JSONObject =
        response(requestId).put("sequence", sequence).put("status", status).put("count", count)

    private fun response(requestId: String): JSONObject =
        JSONObject().put("version", WatchProtocol.VERSION).put("requestId", requestId)

    private fun trace(stage: String) {
        if (BuildConfig.DEBUG) Log.d("VaultNestWearWatch", stage)
    }

    private fun traceFailure(stage: String, error: Throwable) {
        val code = if (error is ApiException) " code=${error.statusCode}" else ""
        trace("$stage failed type=${error.javaClass.simpleName}$code")
    }
}
