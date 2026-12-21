package com.lumen.audio.data.lyrics.providers

import com.lumen.audio.data.innertube.SharedHttpClients
import okhttp3.Call
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Tracks calls for one provider search so early wins can cancel network work. */
internal class LyricsHttpSession : Call.Factory {
    private val lock = Any()
    private val calls = LinkedHashSet<Call>()

    override fun newCall(request: Request): Call {
        val call = SharedHttpClients.api.newCall(request)
        call.timeout().timeout(4, TimeUnit.SECONDS)
        synchronized(lock) {
            if (Thread.currentThread().isInterrupted) call.cancel() else {
                calls.add(call)
                call.timeout().deadline(4, TimeUnit.SECONDS)
            }
        }
        return call
    }

    /** Atomically detach the current round before cancelling its calls. */
    fun cancelAll() {
        val pending = synchronized(lock) { calls.toList().also { calls.clear() } }
        pending.forEach(Call::cancel)
    }
}
