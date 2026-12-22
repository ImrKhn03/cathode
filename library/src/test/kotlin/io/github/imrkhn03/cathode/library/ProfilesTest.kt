package io.github.imrkhn03.cathode.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class ProfilesTest {
    private val store = MemoryStore()
    private val clock = TestClock()
    private val dropped = mutableListOf<String>()
    private var nextId = 1

    private fun registry() = ProfileRegistry(store, { clock.now }, FAST_HASHER, { "p${nextId++}" }, { dropped += it })

    private val registry = registry()

    private fun kid(limitMinutes: Int? = 60) =
        Profile("zoya", "Zoya", ProfileKind.KIDS, setOf("com.netflix.mediaclient", "com.pbs.kids"), limitMinutes)

    private fun ProfileRegistry.withKid(pin: String = "4821"): Profile {
        setPin(pin)
        return (create(ProfileDraft("Zoya", ProfileKind.KIDS, setOf("com.pbs.kids"), 60)) as ProfileEdit.Saved).profile
    }

    @Test
    fun `a new tv has one profile and the built in guest`() {
        assertEquals(listOf(ProfileKind.STANDARD, ProfileKind.GUEST), registry.profiles.map { it.kind })
        assertEquals(ProfileKind.STANDARD, registry.current.kind)
        assertFalse(registry.state.value.pinSet)
    }

    @Test
    fun `a pin is stored as a salted pbkdf2 hash`() {
        val stored = PinHasher().hash("4821")

        val salt = Base64.getDecoder().decode(stored.salt)
        val spec = PBEKeySpec("4821".toCharArray(), salt, stored.iterations, 256)
        val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        assertEquals(Base64.getEncoder().encodeToString(expected), stored.hash)
        assertEquals(16, salt.size)
        assertTrue(stored.iterations >= 100_000)
        assertFalse(stored.toString().contains("4821"))
    }

    @Test
    fun `the same pin hashes differently each time and both hashes accept it`() {
        val hasher = PinHasher()
        val first = hasher.hash("4821")
        val second = hasher.hash("4821")

        assertNotEquals(first.salt, second.salt)
        assertNotEquals(first.hash, second.hash)
        assertTrue(hasher.matches("4821", first))
        assertTrue(hasher.matches("4821", second))
        assertFalse(hasher.matches("4822", first))
        assertFalse(hasher.matches("4821", first.copy(hash = "not base64!")))
    }

    @Test
    fun `a pin is four to eight digits`() {
        for (pin in listOf("0000", "4821", "12345678")) assertTrue(pin, isValidPin(pin))
        for (pin in listOf("", "123", "123456789", "12a4", "12 4", "١٢٣٤", "-123")) assertFalse(pin, isValidPin(pin))
    }

    @Test
    fun `the pin on disk is a hash, never the digits`() {
        registry.setPin("482193")

        assertFalse(store.text()!!.contains("482193"))
        assertTrue(registry.state.value.pinSet)
    }

    @Test
    fun `changing the pin takes the current one`() {
        registry.setPin("4821")

        assertEquals(PinChange.Refused(PinCheck.Required), registry.setPin("1111"))
        assertEquals(PinChange.Refused(PinCheck.Wrong(attemptsLeft = 4)), registry.setPin("1111", currentPin = "0000"))
        assertEquals(PinChange.Changed, registry.setPin("1111", currentPin = "4821"))
        assertEquals(PinCheck.Passed, registry.checkPin("1111"))
        assertEquals(PinChange.BadPin, registry.setPin("12", currentPin = "1111"))
    }

    @Test
    fun `the fifth wrong pin in a row locks it for a minute`() {
        registry.setPin("4821")

        val answers = (1..5).map { registry.checkPin("0000") }

        assertEquals(
            listOf(PinCheck.Wrong(4), PinCheck.Wrong(3), PinCheck.Wrong(2), PinCheck.Wrong(1), PinCheck.Locked(clock.now + MINUTE)),
            answers,
        )
    }

    @Test
    fun `while locked even the right pin is refused, and it works again once the lock ends`() {
        registry.setPin("4821")
        repeat(5) { registry.checkPin("0000") }
        val until = clock.now + MINUTE

        assertEquals(PinCheck.Locked(until), registry.checkPin("4821"))
        clock.now = until - 1
        assertEquals(PinCheck.Locked(until), registry.checkPin("4821"))
        clock.now = until
        assertEquals(PinCheck.Passed, registry.checkPin("4821"))
    }

    @Test
    fun `four wrong pins then the right one starts the count again`() {
        registry.setPin("4821")
        repeat(4) { registry.checkPin("0000") }

        assertEquals(PinCheck.Passed, registry.checkPin("4821"))
        assertEquals(PinCheck.Wrong(attemptsLeft = 4), registry.checkPin("0000"))
    }

    @Test
    fun `each further run of wrong pins locks for longer, up to an hour`() {
        registry.setPin("4821")
        val locks = (1..5).map {
            val answers = (1..5).map { registry.checkPin("0000") }
            val lock = answers.last() as PinCheck.Locked
            val length = lock.untilMs - clock.now
            clock.now = lock.untilMs
            length
        }

        assertEquals(listOf(1 * MINUTE, 5 * MINUTE, 15 * MINUTE, 60 * MINUTE, 60 * MINUTE), locks)
    }

    @Test
    fun `a restart does not clear a lockout or the wrong tries before it`() {
        registry.setPin("4821")
        repeat(3) { registry.checkPin("0000") }

        val restarted = registry()
        assertEquals(PinCheck.Wrong(attemptsLeft = 1), restarted.checkPin("0000"))
        val locked = restarted.checkPin("0000")

        assertEquals(PinCheck.Locked(clock.now + MINUTE), locked)
        assertEquals(locked, registry().checkPin("4821"))
    }

    @Test
    fun `text that is not a pin counts as a wrong try`() {
        registry.setPin("4821")

        assertEquals(PinCheck.Wrong(attemptsLeft = 4), registry.checkPin("48 21"))
        assertEquals(PinCheck.Required, registry.checkPin(null))
        assertEquals(PinCheck.Wrong(attemptsLeft = 3), registry.checkPin("x".repeat(10_000)))
    }

    @Test
    fun `with no pin set there is nothing to check`() {
        assertEquals(PinCheck.Passed, registry.checkPin(null))
        assertEquals(PinCheck.Passed, registry.checkPin("0000"))
    }

    @Test
    fun `a kids profile cannot exist before the pin does`() {
        val draft = ProfileDraft("Zoya", ProfileKind.KIDS, setOf("com.pbs.kids"), 60)

        assertEquals(ProfileEdit.Refused(EditRefusal.PIN_NEEDED), registry.create(draft))
        assertEquals(ProfileEdit.Refused(EditRefusal.PIN_NEEDED), registry.update("main", draft))

        registry.setPin("4821")
        assertEquals(ProfileEdit.Saved(Profile("p1", "Zoya", ProfileKind.KIDS, setOf("com.pbs.kids"), 60)), registry.create(draft))
    }

    @Test
    fun `leaving a kids profile takes the pin`() {
        val kid = registry.withKid()
        assertEquals(SwitchResult.Switched(kid), registry.switchTo(kid.id))

        assertEquals(SwitchResult.Refused(PinCheck.Required), registry.switchTo("main"))
        assertEquals(SwitchResult.Refused(PinCheck.Wrong(attemptsLeft = 4)), registry.switchTo("main", "0000"))
        assertEquals(SwitchResult.Refused(PinCheck.Wrong(attemptsLeft = 3)), registry.switchTo(GUEST_PROFILE_ID, "1234"))
        assertEquals(kid, registry.current)

        assertEquals("main", (registry.switchTo("main", "4821") as SwitchResult.Switched).profile.id)
        assertEquals("main", registry.current.id)
    }

    @Test
    fun `a locked pin keeps a child in the kids profile even with the right digits`() {
        val kid = registry.withKid()
        registry.switchTo(kid.id)
        repeat(5) { registry.switchTo("main", "0000") }

        assertEquals(SwitchResult.Refused(PinCheck.Locked(clock.now + MINUTE)), registry.switchTo("main", "4821"))
        assertEquals(kid, registry.current)
    }

    @Test
    fun `switching between other profiles needs no pin`() {
        registry.setPin("4821")
        val second = (registry.create(ProfileDraft("Sana")) as ProfileEdit.Saved).profile

        assertEquals(SwitchResult.Switched(second), registry.switchTo(second.id))
        assertEquals(SwitchResult.Switched(GUEST_PROFILE), registry.switchTo(GUEST_PROFILE_ID))
        assertEquals(SwitchResult.UnknownProfile, registry.switchTo("nobody"))
        assertEquals(GUEST_PROFILE, registry.current)
    }

    @Test
    fun `the parent gate only asks for the pin while a kids profile is in use`() {
        val kid = registry.withKid()
        assertEquals(PinCheck.Passed, registry.parentGate(null))

        registry.switchTo(kid.id)

        assertEquals(PinCheck.Required, registry.parentGate(null))
        assertEquals(PinCheck.Passed, registry.parentGate("4821"))
    }

    @Test
    fun `when the guest leaves their data is dropped`() {
        registry.switchTo(GUEST_PROFILE_ID)
        assertTrue(dropped.isEmpty())

        registry.switchTo("main")

        assertEquals(listOf(GUEST_PROFILE_ID), dropped)
    }

    @Test
    fun `profiles and who is watching survive a restart`() {
        val kid = registry.withKid()
        registry.switchTo(kid.id)

        val restarted = registry()

        assertEquals(registry.profiles, restarted.profiles)
        assertEquals(kid, restarted.current)
        assertEquals(SwitchResult.Refused(PinCheck.Required), restarted.switchTo("main"))
    }

    @Test
    fun `allow list and limit only stay on a kids profile`() {
        registry.setPin("4821")

        val saved = registry.create(ProfileDraft("  Sana ", ProfileKind.STANDARD, setOf("com.pbs.kids"), 60))
        val kid = registry.create(ProfileDraft("Zoya", ProfileKind.KIDS, setOf(" com.pbs.kids ", ""), null))

        assertEquals(ProfileEdit.Saved(Profile("p1", "Sana")), saved)
        assertEquals(ProfileEdit.Saved(Profile("p2", "Zoya", ProfileKind.KIDS, setOf("com.pbs.kids"), null)), kid)
    }

    @Test
    fun `bad profile details are refused with the reason`() {
        registry.setPin("4821")
        val kid = ProfileDraft("Zoya", ProfileKind.KIDS)

        assertEquals(ProfileEdit.Refused(EditRefusal.BAD_NAME), registry.create(ProfileDraft("  ")))
        assertEquals(ProfileEdit.Refused(EditRefusal.BAD_NAME), registry.create(ProfileDraft("x".repeat(41))))
        assertEquals(ProfileEdit.Refused(EditRefusal.BAD_LIMIT), registry.create(kid.copy(dailyLimitMinutes = 0)))
        assertEquals(ProfileEdit.Refused(EditRefusal.BAD_LIMIT), registry.create(kid.copy(dailyLimitMinutes = 1441)))
        assertTrue(registry.create(kid.copy(dailyLimitMinutes = 1440)) is ProfileEdit.Saved)
        assertEquals(ProfileEdit.Refused(EditRefusal.GUEST_IS_BUILT_IN), registry.create(ProfileDraft("Visitor", ProfileKind.GUEST)))
        assertEquals(ProfileEdit.Refused(EditRefusal.GUEST_IS_BUILT_IN), registry.update(GUEST_PROFILE_ID, ProfileDraft("Visitor")))
        assertEquals(ProfileEdit.Refused(EditRefusal.UNKNOWN_PROFILE), registry.update("nobody", ProfileDraft("Visitor")))
    }

    @Test
    fun `deleting a profile drops its data, but not the one in use, the last one or the guest`() {
        val second = (registry.create(ProfileDraft("Sana")) as ProfileEdit.Saved).profile

        assertEquals(ProfileEdit.Refused(EditRefusal.IN_USE), registry.delete("main"))
        assertEquals(ProfileEdit.Refused(EditRefusal.GUEST_IS_BUILT_IN), registry.delete(GUEST_PROFILE_ID))
        assertEquals(ProfileEdit.Refused(EditRefusal.UNKNOWN_PROFILE), registry.delete("nobody"))
        assertEquals(ProfileEdit.Saved(second), registry.delete(second.id))
        assertEquals(listOf(second.id), dropped)

        registry.switchTo(GUEST_PROFILE_ID)
        assertEquals(ProfileEdit.Refused(EditRefusal.LAST_PROFILE), registry.delete("main"))
        assertNull(registry.find(second.id))
    }

    @Test
    fun `a damaged profile store falls back to a fresh tv`() {
        store.write("""{"profiles":[],"currentId":"x"}""".encodeToByteArray())

        assertEquals(listOf("main", GUEST_PROFILE_ID), registry().profiles.map { it.id })
    }

    @Test
    fun `a standard or guest profile may launch anything`() {
        assertEquals(LaunchDecision.Allowed(), mayLaunch(Profile("main", "Home"), "com.any.app", 99 * HOUR, MONDAY, ZoneOffset.UTC))
        assertEquals(LaunchDecision.Allowed(), mayLaunch(GUEST_PROFILE, "com.any.app", 0, MONDAY, ZoneOffset.UTC))
    }

    @Test
    fun `a kids profile may only launch apps on its allow list`() {
        assertEquals(
            LaunchDecision.Blocked(BlockReason.NOT_ON_ALLOW_LIST),
            mayLaunch(kid(), "com.android.chrome", 0, MONDAY, ZoneOffset.UTC),
        )
        assertEquals(
            LaunchDecision.Blocked(BlockReason.NOT_ON_ALLOW_LIST),
            mayLaunch(kid().copy(allowedApps = emptySet()), "com.pbs.kids", 0, MONDAY, ZoneOffset.UTC),
        )
    }

    @Test
    fun `the daily limit blocks at exactly the limit and not a moment before`() {
        val noon = MONDAY + 12 * HOUR
        val midnight = MONDAY + 24 * HOUR

        assertEquals(
            LaunchDecision.Allowed(untilMs = noon + 1),
            mayLaunch(kid(limitMinutes = 60), "com.pbs.kids", 60 * MINUTE - 1, noon, ZoneOffset.UTC),
        )
        assertEquals(
            LaunchDecision.Blocked(BlockReason.DAILY_LIMIT_REACHED, untilMs = midnight),
            mayLaunch(kid(limitMinutes = 60), "com.pbs.kids", 60 * MINUTE, noon, ZoneOffset.UTC),
        )
        assertEquals(
            LaunchDecision.Blocked(BlockReason.DAILY_LIMIT_REACHED, untilMs = midnight),
            mayLaunch(kid(limitMinutes = 60), "com.pbs.kids", 3 * HOUR, noon, ZoneOffset.UTC),
        )
    }

    @Test
    fun `an allowed launch says when the limit will run out`() {
        val noon = MONDAY + 12 * HOUR

        assertEquals(
            LaunchDecision.Allowed(untilMs = noon + 45 * MINUTE),
            mayLaunch(kid(limitMinutes = 60), "com.pbs.kids", 15 * MINUTE, noon, ZoneOffset.UTC),
        )
        assertEquals(LaunchDecision.Allowed(untilMs = null), mayLaunch(kid(limitMinutes = null), "com.pbs.kids", 9 * HOUR, noon, ZoneOffset.UTC))
    }

    @Test
    fun `time left never runs past midnight, when a new day's allowance starts`() {
        val lateEvening = MONDAY + 23 * HOUR + 40 * MINUTE

        assertEquals(
            LaunchDecision.Allowed(untilMs = MONDAY + 24 * HOUR),
            mayLaunch(kid(limitMinutes = 60), "com.pbs.kids", 0, lateEvening, ZoneOffset.UTC),
        )
    }

    @Test
    fun `midnight is the tv's own midnight`() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        val nineAtNightInIndia = MONDAY + 15 * HOUR + 30 * MINUTE

        assertEquals(
            LaunchDecision.Blocked(BlockReason.DAILY_LIMIT_REACHED, untilMs = MONDAY + 18 * HOUR + 30 * MINUTE),
            mayLaunch(kid(limitMinutes = 60), "com.pbs.kids", 2 * HOUR, nineAtNightInIndia, kolkata),
        )
    }
}
