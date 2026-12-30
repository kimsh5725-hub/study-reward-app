package com.kimsh5725.studyreward.domain

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Per-parent PIN records (#198, 2026-12-25).
 *
 * Each parent sets their own 6-digit PIN on their own device. The
 * record (never the PIN itself) syncs through Firestore
 * families/{familyId}/parentPins/{parentUid} so a child device can
 * accept either parent's PIN offline and still tell which parent
 * unlocked it (actorUid/actorName on bonus/penalty history).
 *
 * A 6-digit PIN has only 10^6 possibilities, so a fast hash synced
 * to Firestore would be reversed immediately if it leaked (Gemini
 * review memo 2026-12-25). Records therefore carry a per-parent
 * random salt and a slow PBKDF2-HMAC-SHA256 hash; verification is
 * constant-time. The legacy single shared PIN (fast SHA-256, local
 * only) stays readable for migration until the first synced record
 * arrives, then it is retired (see ParentPinGate).
 */
data class ParentPinRecord(
    /** Parent Google uid, or [LOCAL_ACTOR_UID] for a PIN set on the
     *  child device itself before any parent record synced. */
    val actorUid: String,
    /** Display name shown in history: 아빠 / 엄마 / 부모님. */
    val actorName: String,
    val saltHex: String,
    val hashHex: String,
    val iterations: Int,
    val updatedAtMs: Long,
) {
    init {
        require(actorUid.isNotBlank()) { "actorUid required" }
        require(actorName.isNotBlank()) { "actorName required" }
        require(saltHex.isNotBlank() && hashHex.isNotBlank()) { "salt/hash required" }
        require(iterations >= ParentPinCrypto.MIN_ITERATIONS) { "iterations too low" }
    }

    val isLocalOnly: Boolean get() = actorUid == LOCAL_ACTOR_UID

    companion object {
        const val LOCAL_ACTOR_UID = "local-parent"
    }
}

object ParentPinCrypto {
    /** PBKDF2 rounds for new records. ~0.1-0.3s per verify on a
     *  phone; two parents means at most two verifies per attempt,
     *  on top of the 5-failure delay in ParentUnlockPolicy. */
    const val ITERATIONS = 100_000

    /** Records below this are refused (downgrade protection). */
    const val MIN_ITERATIONS = 50_000

    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    fun newRecord(
        pin: String,
        actorUid: String,
        actorName: String,
        nowMs: Long,
        salt: ByteArray = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) },
        iterations: Int = ITERATIONS,
    ): ParentPinRecord {
        require(ParentPin.isValidFormat(pin)) { "PIN must be 6 digits" }
        require(salt.size >= SALT_BYTES) { "salt too short" }
        return ParentPinRecord(
            actorUid = actorUid,
            actorName = actorName.take(40),
            saltHex = salt.toHex(),
            hashHex = derive(pin, salt, iterations).toHex(),
            iterations = iterations,
            updatedAtMs = nowMs,
        )
    }

    /** Constant-time comparison against the stored slow hash. */
    fun matches(pin: String, record: ParentPinRecord): Boolean {
        if (!ParentPin.isValidFormat(pin)) return false
        val salt = record.saltHex.fromHex() ?: return false
        val expected = record.hashHex.fromHex() ?: return false
        val actual = derive(pin, salt, record.iterations)
        return MessageDigest.isEqual(actual, expected)
    }

    /** First record [pin] unlocks, or null. Order is the caller's. */
    fun matchAny(pin: String, records: List<ParentPinRecord>): ParentPinRecord? =
        records.firstOrNull { matches(pin, it) }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it) }

    private fun String.fromHex(): ByteArray? {
        if (length % 2 != 0 || isEmpty()) return null
        return try {
            ByteArray(length / 2) { i ->
                substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        } catch (e: NumberFormatException) {
            null
        }
    }

    /** Line format for SharedPreferences, one record per line. */
    fun encode(records: List<ParentPinRecord>): String =
        records.joinToString("\n") { r ->
            listOf(
                URLEncoder.encode(r.actorUid, "UTF-8"),
                URLEncoder.encode(r.actorName, "UTF-8"),
                r.saltHex, r.hashHex, r.iterations, r.updatedAtMs,
            ).joinToString("|")
        }

    /** Malformed lines are skipped, never fatal. */
    fun decode(raw: String?): List<ParentPinRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val p = line.split("|")
            if (p.size != 6) return@mapNotNull null
            try {
                ParentPinRecord(
                    actorUid = URLDecoder.decode(p[0], "UTF-8"),
                    actorName = URLDecoder.decode(p[1], "UTF-8"),
                    saltHex = p[2],
                    hashHex = p[3],
                    iterations = p[4].toInt(),
                    updatedAtMs = p[5].toLong(),
                )
            } catch (e: Exception) {
                null
            }
        }.distinctBy { it.actorUid }.toList()
    }

    /**
     * Merge a freshly downloaded server list into the local cache.
     * The server list is authoritative for synced parents: a parent
     * who changed their PIN replaces their old record (the old PIN
     * stops working here), and a parent who left the family (record
     * deleted) disappears. Local-only records survive only while no
     * synced record exists yet — once parents manage their own PINs
     * the shared/local PIN is retired so it cannot outlive a change
     * or a family departure.
     */
    fun mergeServerRecords(
        local: List<ParentPinRecord>,
        server: List<ParentPinRecord>,
    ): List<ParentPinRecord> {
        if (server.isEmpty()) return local
        return server.distinctBy { it.actorUid }
    }

    /** Replace (or add) one parent's record, keeping the others. */
    fun upsert(
        records: List<ParentPinRecord>,
        record: ParentPinRecord,
    ): List<ParentPinRecord> =
        records.filterNot { it.actorUid == record.actorUid } + record
}

/**
 * Child-mode permission gate (#196): a paired child device must not
 * enter the child home until the accessibility watchdog is on —
 * without it usage is never metered and the lock never engages, so
 * entering anyway silently disables the whole time system. Parent
 * preview and unpaired/test devices are not gated (nothing to
 * enforce yet), and the gate screen itself always offers the
 * PIN-gated parent path so a parent can fix the permission.
 */
/**
 * New-device PIN gate (2026-12-30): a paired child device starts
 * with an empty PIN cache and must download the parents' records
 * before any PIN can verify. It must never invent a local-only PIN
 * in that state — the first server sync would retire it and every
 * real parent PIN would look "wrong" until then. Unpaired/test
 * devices and parent devices keep the set-my-PIN flow.
 */
object ParentPinSetupPolicy {
    enum class GateAction { VERIFY, SET_OWN_PIN, WAIT_FOR_SYNC }

    fun gateAction(pinSet: Boolean, pairedChildDevice: Boolean): GateAction =
        when {
            pinSet -> GateAction.VERIFY
            pairedChildDevice -> GateAction.WAIT_FOR_SYNC
            else -> GateAction.SET_OWN_PIN
        }

    /** Why no PIN can verify yet; never phrased as a wrong PIN. */
    fun missingRecordsMessage(fetchFailed: Boolean): String =
        if (fetchFailed) {
            "부모 PIN 기록을 서버에서 아직 못 받아왔어요. " +
                "PIN이 틀린 게 아니에요. 인터넷 연결을 확인하고 " +
                "잠시 뒤 다시 시도해 주세요."
        } else {
            "부모 PIN 기록이 아직 이 기기에 없어요. " +
                "PIN이 틀린 게 아니에요. 부모 기기에서 내 PIN을 " +
                "설정한 뒤 이 기기에서 동기화가 끝나면 열려요."
        }
}

object ChildPermissionGate {
    enum class Decision { ALLOW, BLOCK_ACCESSIBILITY_OFF }

    fun decide(
        isChildDevice: Boolean,
        paired: Boolean,
        accessibilityOn: Boolean,
        preview: Boolean,
    ): Decision = when {
        preview -> Decision.ALLOW
        !isChildDevice -> Decision.ALLOW
        !paired -> Decision.ALLOW
        accessibilityOn -> Decision.ALLOW
        else -> Decision.BLOCK_ACCESSIBILITY_OFF
    }
}
