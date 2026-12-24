package com.example.data.repo

import android.content.Context
import androidx.room.withTransaction
import com.example.data.db.AppDatabase
import com.example.data.model.CompanySetting
import com.example.data.model.Department
import com.example.data.model.Roles
import com.example.data.model.User
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Local authentication with salted SHA-256 password hashes and a persisted
 * session (survives process death). Mirrors the Flask roles model:
 * admin/manager are privileged; attendance users are scoped helpers.
 */
class AuthRepository(private val db: AppDatabase, context: Context) {

    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    val userCount = db.userDao().countFlow()

    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser

    suspend fun restoreSession() {
        val id = prefs.getLong(KEY_USER_ID, -1L)
        if (id > 0) {
            val user = db.userDao().findById(id)
            if (user != null && user.status == "active") _currentUser.value = user
        }
    }

    sealed interface LoginResult {
        data class Success(val user: User) : LoginResult
        data class Error(val message: String) : LoginResult
    }

    suspend fun login(username: String, password: String): LoginResult {
        val user = db.userDao().findByUsername(username.trim())
            ?: return LoginResult.Error("Invalid username or password")
        if (!verifyPassword(password, user.passwordHash)) {
            return LoginResult.Error("Invalid username or password")
        }
        if (user.status != "active") {
            return LoginResult.Error("This account has been disabled. Please contact the Administrator.")
        }
        prefs.edit().putLong(KEY_USER_ID, user.id).apply()
        _currentUser.value = user
        return LoginResult.Success(user)
    }

    fun logout() {
        prefs.edit().remove(KEY_USER_ID).apply()
        _currentUser.value = null
    }

    // ── The owner's own password ───────────────────────────────────────────

    sealed interface PasswordResult {
        /** [recoveryCode] is shown once, for the owner to write down; null for attendance users. */
        data class Ok(val recoveryCode: String?) : PasswordResult
        data class Error(val message: String) : PasswordResult
    }

    /** First run: the owner's account, their company name and the usual departments. */
    suspend fun createOwner(company: String, fullName: String, username: String, password: String): PasswordResult {
        if (fullName.isBlank() || username.isBlank()) return PasswordResult.Error("Naam aur username dono bharo.")
        passwordProblem(password)?.let { return PasswordResult.Error(it) }
        val created = db.withTransaction {
            if (db.userDao().count() > 0) return@withTransaction false
            db.userDao().upsert(
                User(
                    username = username.trim(), fullName = fullName.trim(),
                    passwordHash = hashPassword(password), role = Roles.ADMIN,
                ),
            )
            db.companyDao().upsert(CompanySetting(name = company.trim().ifBlank { "SmartWorker" }))
            for (d in listOf("Masonry", "Electrical", "Carpentry", "Plumbing", "Painting", "Steel Fixing", "Helper")) {
                db.departmentDao().upsert(Department(name = d))
            }
            true
        }
        if (!created) return PasswordResult.Error("Account pehle se bana hua hai.")
        login(username, password)
        return PasswordResult.Ok(newRecoveryCode())
    }

    /**
     * Change the signed-in user's password. [current] may be null only while
     * they still have a published default password, which proves nothing.
     */
    suspend fun changeOwnPassword(current: String?, new: String, fullName: String? = null): PasswordResult {
        val user = _currentUser.value?.let { db.userDao().findById(it.id) }
            ?: return PasswordResult.Error("Pehle login karo.")
        val proven = if (current == null) usesPublicPassword(user) else verifyPassword(current, user.passwordHash)
        if (!proven) return PasswordResult.Error("Purana password galat hai.")
        passwordProblem(new)?.let { return PasswordResult.Error(it) }
        val updated = user.copy(
            passwordHash = hashPassword(new),
            fullName = fullName?.trim()?.ifBlank { null } ?: user.fullName,
        )
        db.userDao().upsert(updated)
        val code = if (user.role == Roles.ADMIN) newRecoveryCode() else null
        _currentUser.value = updated
        return PasswordResult.Ok(code)
    }

    /** Forgotten password. Signs the owner in and replaces the code, so each code works once. */
    suspend fun resetWithRecoveryCode(code: String, new: String): PasswordResult {
        val stored = recoveryHash ?: return PasswordResult.Error("Is phone par recovery code nahi bana hai.")
        if (!verifyPassword(normaliseCode(code), stored)) return PasswordResult.Error("Recovery code galat hai.")
        passwordProblem(new)?.let { return PasswordResult.Error(it) }
        val owner = db.userDao().owner() ?: return PasswordResult.Error("Malik ka account nahi mila.")
        db.userDao().upsert(owner.copy(passwordHash = hashPassword(new)))
        login(owner.username, new)
        return PasswordResult.Ok(newRecoveryCode())
    }

    /** Travels with a backup, so the code written down still works on a new phone. */
    var recoveryHash: String?
        get() = prefs.getString(KEY_RECOVERY, null)
        set(value) = prefs.edit().putString(KEY_RECOVERY, value).apply()

    private fun newRecoveryCode(): String {
        val random = SecureRandom()
        val code = String(CharArray(10) { CODE_LETTERS[random.nextInt(CODE_LETTERS.length)] })
        recoveryHash = hashPassword(code)
        return code.chunked(5).joinToString("-")
    }

    suspend fun refreshCurrentUser() {
        val id = _currentUser.value?.id ?: return
        _currentUser.value = db.userDao().findById(id)
    }

    /** Create or update an attendance user (admin action). */
    suspend fun saveAttendanceUser(
        existingId: Long?,
        username: String,
        fullName: String,
        phone: String?,
        password: String?,
        assignedSiteIds: List<Long>,
        assignedProjectIds: List<Long>,
    ): String? {
        val trimmed = username.trim()
        if (trimmed.isBlank() || fullName.isBlank()) return "Name and username are required."
        val clash = db.userDao().findByUsername(trimmed)
        if (clash != null && clash.id != existingId) return "Username already exists."
        val existing = existingId?.let { db.userDao().findById(it) }
        if (existing == null && password.isNullOrBlank()) return "Password is required for a new user."
        if (!password.isNullOrBlank()) passwordProblem(password)?.let { return it }

        val user = (existing ?: User(
            username = trimmed,
            passwordHash = hashPassword(password!!),
            fullName = fullName,
            role = Roles.ATTENDANCE,
        )).copy(
            username = trimmed,
            fullName = fullName,
            phone = phone,
            assignedSiteIds = assignedSiteIds.joinToString(","),
            assignedProjectIds = assignedProjectIds.joinToString(","),
            passwordHash = if (!password.isNullOrBlank()) hashPassword(password) else (existing?.passwordHash ?: return "Password is required."),
        )
        db.userDao().upsert(user)
        return null
    }

    suspend fun toggleUserStatus(userId: Long) {
        val user = db.userDao().findById(userId) ?: return
        db.userDao().upsert(user.copy(status = if (user.status == "active") "disabled" else "active"))
    }

    suspend fun deleteUser(userId: Long) {
        db.userDao().findById(userId)?.let { db.userDao().delete(it) }
    }

    companion object {
        private const val KEY_USER_ID = "user_id"
        private const val KEY_RECOVERY = "recovery_hash"

        /** No 0/O or 1/I/L: the code is copied by hand. */
        private const val CODE_LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

        /** Printed in earlier versions of the app and its public source. */
        private val PUBLIC_PASSWORDS = listOf("admin123", "super123", "suresh123")

        fun usesPublicPassword(user: User): Boolean = PUBLIC_PASSWORDS.any { verifyPassword(it, user.passwordHash) }

        fun passwordProblem(password: String): String? = when {
            password.length < 6 -> "Password kam se kam 6 akshar ka rakho."
            password in PUBLIC_PASSWORDS -> "Ye password sabko pata hai. Doosra chuno."
            else -> null
        }

        private fun normaliseCode(code: String) = code.uppercase().filter { it.isLetterOrDigit() }

        fun hashPassword(password: String): String {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val digest = sha256(salt + password.toByteArray(Charsets.UTF_8))
            return "${salt.toHex()}:${digest.toHex()}"
        }

        fun verifyPassword(password: String, stored: String): Boolean {
            val parts = stored.split(':')
            if (parts.size != 2) return false
            val salt = parts[0].hexToBytes() ?: return false
            val digest = sha256(salt + password.toByteArray(Charsets.UTF_8))
            return MessageDigest.isEqual(digest, parts[1].hexToBytes())
        }

        private fun sha256(input: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(input)

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

        private fun String.hexToBytes(): ByteArray? {
            if (length % 2 != 0) return null
            return try {
                ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            } catch (_: NumberFormatException) {
                null
            }
        }
    }
}
