package com.teamnative.gymup.api

import com.teamnative.gymup.core.JwtService
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class Credentials(
    @field:NotBlank @field:Email @field:Size(max = 254) val email: String,
    @field:Size(min = 12, max = 128) val password: String,
)
data class RefreshRequest(@field:Size(min = 40, max = 128) val refreshToken: String)
data class TokenPair(
    val userId: String, val accessToken: String, val refreshToken: String,
    val tokenType: String, val expiresAt: String, val refreshExpiresAt: String,
)

@Service
class AccountService(private val jdbc: JdbcTemplate, private val jwt: JwtService) {
    private val random = SecureRandom()
    private val dummyHash = passwordHash("dummy-password-for-timing")

    fun throttle(address: String): Int {
        val state = jdbc.queryForMap(
            """INSERT INTO auth_rate_limits (bucket) VALUES (?)
               ON CONFLICT (bucket) DO UPDATE SET
               attempts = CASE WHEN auth_rate_limits.started_at <= now() - interval '15 minutes' THEN 1 ELSE auth_rate_limits.attempts + 1 END,
               started_at = CASE WHEN auth_rate_limits.started_at <= now() - interval '15 minutes' THEN now() ELSE auth_rate_limits.started_at END
               RETURNING attempts, GREATEST(1, CEIL(EXTRACT(EPOCH FROM started_at + interval '15 minutes' - now())))::integer AS retry_after_seconds""".trimIndent(),
            digest(address),
        )
        val remaining = (30 - (state["attempts"] as Number).toInt()).coerceAtLeast(0)
        if ((state["attempts"] as Number).toInt() > 30) {
            throw ApiException(
                HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Authentication request limit reached",
                remainingAttempts = 0, retryAfterSeconds = (state["retry_after_seconds"] as Number).toInt(),
            )
        }
        return remaining
    }

    @Transactional
    fun register(body: Credentials): TokenPair {
        val id = UUID.randomUUID().toString()
        val inserted = jdbc.update(
            "INSERT INTO auth_accounts (id, email, password_hash) VALUES (?, ?, ?) ON CONFLICT (email) DO NOTHING",
            id, email(body.email), passwordHash(body.password),
        )
        if (inserted == 0) throw ApiException(HttpStatus.CONFLICT, "EMAIL_ALREADY_REGISTERED", "Email is already registered")
        return newSession(id)
    }

    @Transactional
    fun login(body: Credentials, remainingAttempts: Int): TokenPair {
        val account = jdbc.queryForList("SELECT id, password_hash FROM auth_accounts WHERE email = ?", email(body.email)).firstOrNull()
        val valid = verify(body.password, account?.get("password_hash")?.toString() ?: dummyHash)
        if (account == null || !valid) throw ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is incorrect", remainingAttempts = remainingAttempts)
        return newSession(account["id"].toString())
    }

    @Transactional(noRollbackFor = [ApiException::class])
    fun refresh(token: String): TokenPair {
        val hash = digest(token)
        val session = sessionForToken(hash) ?: invalidRefresh()
        val id = session["id"].toString()
        val used = jdbc.queryForObject("SELECT used FROM auth_refresh_tokens WHERE token_hash = ?", Boolean::class.java, hash) ?: true
        if (used) {
            jdbc.update("UPDATE auth_sessions SET revoked = true WHERE id = ?", id)
            invalidRefresh()
        }
        if (session["revoked"] == true || (session["expires_at"] as java.sql.Timestamp).toInstant() <= Instant.now()) invalidRefresh()
        jdbc.update("UPDATE auth_refresh_tokens SET used = true WHERE token_hash = ?", hash)
        return tokens(session["user_id"].toString(), id, (session["expires_at"] as java.sql.Timestamp).toInstant())
    }

    @Transactional
    fun logout(token: String) {
        val session = sessionForToken(digest(token)) ?: return
        jdbc.update("UPDATE auth_sessions SET revoked = true WHERE id = ?", session["id"])
    }

    private fun sessionForToken(hash: String): Map<String, Any?>? = jdbc.queryForList(
        "SELECT s.* FROM auth_sessions s JOIN auth_refresh_tokens t ON t.session_id = s.id WHERE t.token_hash = ? FOR UPDATE OF s", hash,
    ).firstOrNull()

    private fun newSession(userId: String): TokenPair {
        val id = UUID.randomUUID().toString()
        val expires = Instant.now().plusSeconds(30L * 24 * 60 * 60)
        jdbc.update("INSERT INTO auth_sessions (id, user_id, expires_at) VALUES (?, ?, ?)", id, userId, java.sql.Timestamp.from(expires))
        return tokens(userId, id, expires)
    }

    private fun tokens(userId: String, sessionId: String, expires: Instant): TokenPair {
        val refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(48).also(random::nextBytes))
        jdbc.update("INSERT INTO auth_refresh_tokens (token_hash, session_id) VALUES (?, ?)", digest(refresh), sessionId)
        val access = jwt.issue(userId, sessionId)
        return TokenPair(userId, access.accessToken, refresh, "Bearer", access.expiresAt, expires.toString())
    }

    private fun email(value: String): String = value.trim().lowercase(Locale.ROOT)
    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun passwordHash(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        return Base64.getEncoder().encodeToString(salt) + ":" + Base64.getEncoder().encodeToString(derive(password, salt))
    }
    private fun verify(password: String, encoded: String): Boolean {
        val parts = encoded.split(':')
        return MessageDigest.isEqual(derive(password, Base64.getDecoder().decode(parts[0])), Base64.getDecoder().decode(parts[1]))
    }
    private fun derive(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }
    private fun invalidRefresh(): Nothing = throw ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Refresh token is invalid, expired or reused")
}

@RestController
@RequestMapping("/api/v1/auth")
class AccountController(private val service: AccountService) {
    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    fun register(@Valid @RequestBody body: Credentials, request: HttpServletRequest): TokenPair {
        service.throttle(request.remoteAddr)
        return service.register(body)
    }
    @PostMapping("/login")
    fun login(@Valid @RequestBody body: Credentials, request: HttpServletRequest): TokenPair {
        val remaining = service.throttle(request.remoteAddr)
        return service.login(body, remaining)
    }
    @PostMapping("/refresh")
    fun refresh(@Valid @RequestBody body: RefreshRequest, request: HttpServletRequest): TokenPair {
        service.throttle(request.remoteAddr)
        return service.refresh(body.refreshToken)
    }
    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(@Valid @RequestBody body: RefreshRequest) = service.logout(body.refreshToken)
}
