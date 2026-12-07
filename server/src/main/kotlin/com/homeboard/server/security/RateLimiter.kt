package com.homeboard.server.security

import java.util.concurrent.ConcurrentHashMap

class RateLimiter(
    private val maxAttempts: Int = 5,
    private val windowMs: Long = 60_000L,
    private val lockoutMs: Long = 5 * 60_000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private data class Bucket(
        val failures: MutableList<Long> = mutableListOf(),
        var lockedUntilMs: Long = 0L,
    )

    private val buckets = ConcurrentHashMap<String, Bucket>()

    fun isBlocked(key: String): Boolean {
        val now = clock()
        val bucket = buckets[key] ?: return false
        synchronized(bucket) {
            return bucket.lockedUntilMs > now
        }
    }

    fun retryAfterSeconds(key: String): Long {
        val now = clock()
        val bucket = buckets[key] ?: return 0L
        synchronized(bucket) {
            val remaining = (bucket.lockedUntilMs - now).coerceAtLeast(0L)
            return (remaining + 999L) / 1000L
        }
    }

    fun recordFailure(key: String) {
        val now = clock()
        val bucket = buckets.computeIfAbsent(key) { Bucket() }
        synchronized(bucket) {
            bucket.failures.removeAll { now - it > windowMs }
            bucket.failures.add(now)
            if (bucket.failures.size >= maxAttempts) {
                bucket.lockedUntilMs = now + lockoutMs
                bucket.failures.clear()
            }
        }
    }

    fun recordSuccess(key: String) {
        buckets.remove(key)
    }
}
