/*
 * Copyright 2026 Ritense BV, the Netherlands.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.ritense.partnerportal.valtimoapp

import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Valtimo signs every request to the app's host routes: HMAC-SHA256 over
 * `METHOD\npath\ntimestamp\nsha256(body)`, keyed with the secret the administrator entered when
 * registering the app. A side-effecting request is accepted once, which is what closes replays
 * within the five-minute window.
 */
class ValtimoAppHmac(
    secret: String,
    private val clock: () -> Instant = Instant::now,
) {
    private val key = SecretKeySpec(secret.toByteArray(Charsets.UTF_8), ALGORITHM)
    private val seen = ConcurrentHashMap<String, Instant>()

    fun verify(
        method: String,
        path: String,
        timestamp: String?,
        signature: String?,
        body: ByteArray,
    ): Boolean {
        if (timestamp == null || signature == null) return false
        val sentAt = runCatching { Instant.parse(timestamp) }.getOrNull() ?: return false
        val now = clock()
        if (Duration.between(sentAt, now).abs() > MAX_DRIFT) return false

        val expected = sign(method, path, timestamp, body)
        if (!MessageDigest.isEqual(expected.toByteArray(), signature.lowercase().toByteArray())) return false

        if (method.uppercase() !in SIDE_EFFECTING) return true
        seen.entries.removeIf { Duration.between(it.value, now) > MAX_DRIFT }
        return seen.putIfAbsent(signature, now) == null
    }

    fun sign(
        method: String,
        path: String,
        timestamp: String,
        body: ByteArray,
    ): String {
        val bodyHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body))
        val mac = Mac.getInstance(ALGORITHM).apply { init(key) }
        return HexFormat.of().formatHex(mac.doFinal("${method.uppercase()}\n$path\n$timestamp\n$bodyHash".toByteArray(Charsets.UTF_8)))
    }

    private companion object {
        const val ALGORITHM = "HmacSHA256"
        val MAX_DRIFT: Duration = Duration.ofMinutes(5)
        val SIDE_EFFECTING = setOf("POST", "PUT", "PATCH", "DELETE")
    }
}
