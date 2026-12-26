package com.kavir.assistant.ai

enum class Mode { AUTO, ONLINE, OFFLINE }

enum class Link { NOT_CONFIGURED, FORCED_OFFLINE, NO_NETWORK, UNTESTED, CONNECTED, ERROR }

/**
 * Decides whether to try Gemini now, and remembers how the last try went.
 * AUTO rests after a failure (30 s, doubling to 5 min); ONLINE tries every time.
 */
class Connection(
    private val mode: () -> Mode,
    private val configured: () -> Boolean,
    private val network: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis
) {
    @Volatile var lastError: GatewayResult.Fail? = null
        private set
    @Volatile private var succeeded = false
    @Volatile private var failures = 0
    @Volatile private var restUntil = 0L

    fun shouldTry(): Boolean = when {
        mode() == Mode.OFFLINE || !configured() || !network() -> false
        mode() == Mode.ONLINE -> true
        else -> clock() >= restUntil
    }

    fun success() {
        succeeded = true
        reset()
    }

    fun failure(f: GatewayResult.Fail) {
        // A refused or empty answer says nothing about the connection.
        if (f.code == "empty_answer" || f.code == "bad_request" || f.code == "too_large") return
        lastError = f
        failures++
        restUntil = clock() + if (f.retryable) minOf(30_000L shl minOf(failures - 1, 4), 300_000L) else 300_000L
    }

    /** Call when the network comes back or the settings change. */
    fun reset() {
        lastError = null
        failures = 0
        restUntil = 0L
    }

    /** Settings changed: an earlier success no longer says anything. */
    fun forget() {
        succeeded = false
        reset()
    }

    fun link(): Link = when {
        mode() == Mode.OFFLINE -> Link.FORCED_OFFLINE
        !configured() -> Link.NOT_CONFIGURED
        !network() -> Link.NO_NETWORK
        lastError != null -> Link.ERROR
        succeeded -> Link.CONNECTED
        else -> Link.UNTESTED
    }
}
