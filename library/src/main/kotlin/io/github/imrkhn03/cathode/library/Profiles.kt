package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

const val GUEST_PROFILE_ID = "guest"

@Serializable
enum class ProfileKind { STANDARD, KIDS, GUEST }

/** [allowedApps] and [dailyLimitMinutes] only apply to a kids profile and are empty on any other. */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    val kind: ProfileKind = ProfileKind.STANDARD,
    val allowedApps: Set<String> = emptySet(),
    val dailyLimitMinutes: Int? = null,
)

val GUEST_PROFILE = Profile(GUEST_PROFILE_ID, "Guest", ProfileKind.GUEST)

data class ProfileDraft(
    val name: String,
    val kind: ProfileKind = ProfileKind.STANDARD,
    val allowedApps: Set<String> = emptySet(),
    val dailyLimitMinutes: Int? = null,
)

data class ProfilesSnapshot(val profiles: List<Profile>, val current: Profile, val pinSet: Boolean)

enum class BlockReason { NOT_ON_ALLOW_LIST, DAILY_LIMIT_REACHED }

sealed interface LaunchDecision {
    /** [untilMs] is when the daily limit runs out if the app stays open. Null when nothing limits it. */
    data class Allowed(val untilMs: Long? = null) : LaunchDecision

    /** [untilMs] is when the block lifts by itself, which for a daily limit is the next midnight. */
    data class Blocked(val reason: BlockReason, val untilMs: Long? = null) : LaunchDecision
}

/**
 * Only a kids profile restricts anything. [usageTodayMs] is the time this profile has already had the
 * screen today, which the caller measures.
 */
fun mayLaunch(
    profile: Profile,
    packageName: String,
    usageTodayMs: Long,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): LaunchDecision {
    if (profile.kind != ProfileKind.KIDS) return LaunchDecision.Allowed()
    if (packageName !in profile.allowedApps) return LaunchDecision.Blocked(BlockReason.NOT_ON_ALLOW_LIST)
    val limitMs = profile.dailyLimitMinutes?.let { it * MS_PER_MINUTE } ?: return LaunchDecision.Allowed()
    val midnight = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().plusDays(1)
        .atStartOfDay(zone).toInstant().toEpochMilli()
    val leftMs = limitMs - usageTodayMs
    return when {
        leftMs <= 0 -> LaunchDecision.Blocked(BlockReason.DAILY_LIMIT_REACHED, midnight)
        else -> LaunchDecision.Allowed(minOf(nowMs + leftMs, midnight))
    }
}

@Serializable
data class PinHash(val salt: String, val hash: String, val iterations: Int) {
    internal fun wellFormed(): Boolean =
        iterations in 1..MAX_ITERATIONS && base64OrNull(salt)?.size == SALT_BYTES && base64OrNull(hash)?.size == HASH_BYTES

    internal companion object {
        const val SALT_BYTES = 16
        const val HASH_BYTES = 32
        const val MAX_ITERATIONS = 5_000_000
    }
}

internal fun base64OrNull(text: String): ByteArray? =
    try {
        Base64.getDecoder().decode(text)
    } catch (_: IllegalArgumentException) {
        null
    }

fun isValidPin(pin: String): Boolean = pin.length in 4..8 && pin.all { it in '0'..'9' }

class PinHasher(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val random: SecureRandom = SecureRandom(),
) {
    fun hash(pin: String): PinHash {
        val salt = ByteArray(PinHash.SALT_BYTES).also(random::nextBytes)
        val encoder = Base64.getEncoder()
        return PinHash(encoder.encodeToString(salt), encoder.encodeToString(derive(pin, salt, iterations)), iterations)
    }

    fun matches(pin: String, stored: PinHash): Boolean {
        val salt = base64OrNull(stored.salt) ?: return false
        val expected = base64OrNull(stored.hash) ?: return false
        return MessageDigest.isEqual(derive(pin, salt, stored.iterations), expected)
    }

    private fun derive(pin: String, salt: ByteArray, rounds: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, rounds, PinHash.HASH_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val DEFAULT_ITERATIONS = 120_000
    }
}

sealed interface PinCheck {
    data object Passed : PinCheck

    /** A PIN is needed and none was given. */
    data object Required : PinCheck

    data class Wrong(val attemptsLeft: Int) : PinCheck

    data class Locked(val untilMs: Long) : PinCheck
}

sealed interface SwitchResult {
    data class Switched(val profile: Profile) : SwitchResult

    data object UnknownProfile : SwitchResult

    data class Refused(val check: PinCheck) : SwitchResult
}

sealed interface PinChange {
    data object Changed : PinChange

    /** The new PIN is not 4 to 8 digits. */
    data object BadPin : PinChange

    data class Refused(val check: PinCheck) : PinChange
}

enum class EditRefusal(val message: String) {
    UNKNOWN_PROFILE("There is no such profile"),
    BAD_NAME("A profile needs a name of up to $MAX_NAME_LENGTH characters"),
    BAD_LIMIT("A daily limit is between 1 and $MINUTES_PER_DAY minutes"),
    TOO_MANY_APPS("A kids profile allows at most $MAX_ALLOWED_APPS apps"),
    PIN_NEEDED("Set a PIN before making a kids profile"),
    GUEST_IS_BUILT_IN("The guest profile is built in and cannot be changed"),
    IN_USE("Switch to another profile before deleting this one"),
    LAST_PROFILE("The TV needs at least one profile"),
}

sealed interface ProfileEdit {
    data class Saved(val profile: Profile) : ProfileEdit

    data class Refused(val reason: EditRefusal) : ProfileEdit
}

/** The PIN is left out on purpose: a hash of a few digits is as good as the digits to anyone holding the file. */
@Serializable
data class ProfilesBackup(val profiles: List<Profile>, val currentId: String) {
    /** What is wrong with this set of profiles, or null when it can be restored as it is. */
    internal fun problem(): String? {
        val ids = profiles.map { it.id }
        return when {
            profiles.isEmpty() -> "it has no profiles"
            ids.any { it.isBlank() } || ids.distinct().size != ids.size -> "its profile ids are not unique"
            profiles.any { it.id == GUEST_PROFILE_ID || it.kind == ProfileKind.GUEST } -> "it redefines the guest profile"
            profiles.any { ProfileDraft(it.name, it.kind, it.allowedApps, it.dailyLimitMinutes).refusal() != null || it != it.normalized() } ->
                "one of its profiles is not valid"
            currentId != GUEST_PROFILE_ID && currentId !in ids -> "its current profile does not exist"
            else -> null
        }
    }

    internal val hasKids: Boolean get() = profiles.any { it.kind == ProfileKind.KIDS }
}

/**
 * The people who use this TV, who is using it now, and the one parental PIN. A kids profile cannot be
 * left, edited or deleted without that PIN, and one cannot exist before the PIN does.
 *
 * [dropData] is told when a profile's watchlist, history and rows must go: on delete, and when the guest leaves.
 */
class ProfileRegistry(
    private val store: BlobStore,
    private val nowMs: () -> Long,
    private val hasher: PinHasher = PinHasher(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val dropData: (profileId: String) -> Unit = {},
) {
    private val lock = Any()
    private var saved = load()
    private val view = MutableStateFlow(saved.snapshot())

    val state: StateFlow<ProfilesSnapshot> get() = view

    val current: Profile get() = view.value.current

    val profiles: List<Profile> get() = view.value.profiles

    fun find(id: String): Profile? = profiles.firstOrNull { it.id == id }

    fun create(draft: ProfileDraft): ProfileEdit = synchronized(lock) {
        refusal(draft)?.let { return ProfileEdit.Refused(it) }
        val profile = draft.toProfile(newId())
        commit(saved.copy(profiles = saved.profiles + profile))
        ProfileEdit.Saved(profile)
    }

    fun update(id: String, draft: ProfileDraft): ProfileEdit = synchronized(lock) {
        if (id == GUEST_PROFILE_ID) return ProfileEdit.Refused(EditRefusal.GUEST_IS_BUILT_IN)
        if (saved.profiles.none { it.id == id }) return ProfileEdit.Refused(EditRefusal.UNKNOWN_PROFILE)
        refusal(draft)?.let { return ProfileEdit.Refused(it) }
        val profile = draft.toProfile(id)
        commit(saved.copy(profiles = saved.profiles.map { if (it.id == id) profile else it }))
        ProfileEdit.Saved(profile)
    }

    fun delete(id: String): ProfileEdit = synchronized(lock) {
        if (id == GUEST_PROFILE_ID) return ProfileEdit.Refused(EditRefusal.GUEST_IS_BUILT_IN)
        val profile = saved.profiles.firstOrNull { it.id == id } ?: return ProfileEdit.Refused(EditRefusal.UNKNOWN_PROFILE)
        if (saved.currentId == id) return ProfileEdit.Refused(EditRefusal.IN_USE)
        if (saved.profiles.size == 1) return ProfileEdit.Refused(EditRefusal.LAST_PROFILE)
        commit(saved.copy(profiles = saved.profiles - profile))
        dropData(id)
        ProfileEdit.Saved(profile)
    }

    /** Leaving a kids profile takes the PIN. Any other switch is free. */
    fun switchTo(id: String, pin: String? = null): SwitchResult = synchronized(lock) {
        val target = find(id) ?: return SwitchResult.UnknownProfile
        val from = current
        if (target.id == from.id) return SwitchResult.Switched(target)
        if (from.kind == ProfileKind.KIDS) {
            val check = check(pin)
            if (check != PinCheck.Passed) return SwitchResult.Refused(check)
        }
        commit(saved.copy(currentId = id))
        if (from.kind == ProfileKind.GUEST) dropData(GUEST_PROFILE_ID)
        SwitchResult.Switched(target)
    }

    /** Passes when no PIN has been set. A wrong PIN counts towards the lockout. */
    fun checkPin(pin: String?): PinCheck = synchronized(lock) { check(pin) }

    /** The check for anything a child must not do alone: it only asks for the PIN while a kids profile is in use. */
    fun parentGate(pin: String?): PinCheck = synchronized(lock) {
        if (current.kind == ProfileKind.KIDS) check(pin) else PinCheck.Passed
    }

    /** Changing an existing PIN takes the current one. */
    fun setPin(newPin: String, currentPin: String? = null): PinChange = synchronized(lock) {
        if (!isValidPin(newPin)) return PinChange.BadPin
        val check = check(currentPin)
        if (check != PinCheck.Passed) return PinChange.Refused(check)
        store(newPin)
        PinChange.Changed
    }

    /** Replaces a forgotten PIN without asking for it. Only the TV's owner should reach this. */
    fun resetPin(newPin: String): PinChange = synchronized(lock) {
        if (!isValidPin(newPin)) return PinChange.BadPin
        store(newPin)
        PinChange.Changed
    }

    internal fun backup(): ProfilesBackup = synchronized(lock) { ProfilesBackup(saved.profiles, saved.currentId) }

    /** False, changing nothing, when [backup] has a kids profile and this TV has no PIN to hold it. */
    internal fun canRestore(backup: ProfilesBackup): Boolean = synchronized(lock) { saved.pin != null || !backup.hasKids }

    /** [backup] must already have passed [ProfilesBackup.problem] and [canRestore]. This TV keeps its own PIN. */
    internal fun restore(backup: ProfilesBackup) = synchronized(lock) {
        val wasGuest = current.kind == ProfileKind.GUEST
        commit(saved.copy(profiles = backup.profiles, currentId = backup.currentId))
        if (wasGuest && backup.currentId != GUEST_PROFILE_ID) dropData(GUEST_PROFILE_ID)
    }

    private fun refusal(draft: ProfileDraft): EditRefusal? =
        draft.refusal() ?: EditRefusal.PIN_NEEDED.takeIf { draft.kind == ProfileKind.KIDS && saved.pin == null }

    private fun store(pin: String) {
        commit(saved.copy(pin = hasher.hash(pin), wrongPins = 0, lockouts = 0, lockedUntilMs = 0))
    }

    private fun check(pin: String?): PinCheck {
        val stored = saved.pin ?: return PinCheck.Passed
        val now = nowMs()
        if (now < saved.lockedUntilMs) return PinCheck.Locked(saved.lockedUntilMs)
        if (pin == null) return PinCheck.Required
        if (isValidPin(pin) && hasher.matches(pin, stored)) {
            if (saved.wrongPins != 0 || saved.lockouts != 0) commit(saved.copy(wrongPins = 0, lockouts = 0, lockedUntilMs = 0))
            return PinCheck.Passed
        }
        val wrong = saved.wrongPins + 1
        if (wrong < MAX_WRONG_PINS) {
            commit(saved.copy(wrongPins = wrong))
            return PinCheck.Wrong(MAX_WRONG_PINS - wrong)
        }
        val until = now + lockoutMs(saved.lockouts)
        commit(saved.copy(wrongPins = 0, lockouts = saved.lockouts + 1, lockedUntilMs = until))
        return PinCheck.Locked(until)
    }

    private fun commit(next: ProfilesState) {
        store.write(StoreJson.encodeToString(ProfilesState.serializer(), next).encodeToByteArray())
        saved = next
        view.value = next.snapshot()
    }

    private fun load(): ProfilesState {
        val stored = store.read()?.let { bytes ->
            try {
                StoreJson.decodeFromString(ProfilesState.serializer(), bytes.decodeToString())
            } catch (_: SerializationException) {
                null
            }
        }
        return stored?.takeIf { it.usable() } ?: ProfilesState(listOf(FIRST_PROFILE), FIRST_PROFILE.id)
    }

    companion object {
        const val MAX_WRONG_PINS = 5

        /** How long the PIN stays locked after each run of [MAX_WRONG_PINS] wrong ones, growing until one is right. */
        fun lockoutMs(earlierLockouts: Int): Long = LOCKOUT_MINUTES[earlierLockouts.coerceIn(0, LOCKOUT_MINUTES.lastIndex)] * MS_PER_MINUTE

        private val LOCKOUT_MINUTES = listOf(1, 5, 15, 60)
        private val FIRST_PROFILE = Profile(id = "main", name = "Home")
    }
}

@Serializable
private data class ProfilesState(
    val profiles: List<Profile>,
    val currentId: String,
    val pin: PinHash? = null,
    val wrongPins: Int = 0,
    val lockouts: Int = 0,
    val lockedUntilMs: Long = 0,
) {
    fun usable(): Boolean {
        val listed = ProfilesBackup(profiles, currentId)
        return listed.problem() == null && pin?.wellFormed() != false && (pin != null || !listed.hasKids)
    }

    fun snapshot(): ProfilesSnapshot {
        val everyone = profiles + GUEST_PROFILE
        return ProfilesSnapshot(
            profiles = everyone,
            current = everyone.firstOrNull { it.id == currentId } ?: profiles.first(),
            pinSet = pin != null,
        )
    }
}

private fun ProfileDraft.refusal(): EditRefusal? {
    val limit = dailyLimitMinutes
    return when {
        kind == ProfileKind.GUEST -> EditRefusal.GUEST_IS_BUILT_IN
        name.isBlank() || name.trim().length > MAX_NAME_LENGTH || name.any { it.isISOControl() } -> EditRefusal.BAD_NAME
        kind == ProfileKind.KIDS && limit != null && limit !in 1..MINUTES_PER_DAY -> EditRefusal.BAD_LIMIT
        kind == ProfileKind.KIDS && allowedApps.size > MAX_ALLOWED_APPS -> EditRefusal.TOO_MANY_APPS
        else -> null
    }
}

private fun ProfileDraft.toProfile(id: String): Profile = Profile(id, name, kind, allowedApps, dailyLimitMinutes).normalized()

private fun Profile.normalized(): Profile = when (kind) {
    ProfileKind.KIDS -> copy(name = name.trim(), allowedApps = allowedApps.map { it.trim() }.filter { it.isNotEmpty() }.toSet())
    else -> copy(name = name.trim(), allowedApps = emptySet(), dailyLimitMinutes = null)
}

private const val MAX_NAME_LENGTH = 40
internal const val MAX_ALLOWED_APPS = 500
private const val MINUTES_PER_DAY = 1440
private const val MS_PER_MINUTE = 60_000L
