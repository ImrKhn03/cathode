package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * While a kids profile is in use, creating, changing and deleting profiles also take the PIN, so a
 * child with a household remote cannot edit their way out.
 */
class ProfilesFeature(private val registry: ProfileRegistry) : Feature {
    override val name = "profiles"

    override val events: Flow<FeatureEvent> = registry.state.drop(1).map { snapshot ->
        FeatureEvent(
            buildJsonObject {
                put("changed", "profiles")
                put("current", snapshot.current.id)
            },
        )
    }

    override fun permission(action: String): Permission? = when (action) {
        "list", "current" -> Permission.READ
        "switch" -> Permission.NAVIGATE
        "create", "update", "delete", "setPin" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "list" -> buildJsonObject {
            put("profiles", encode(ListSerializer(Profile.serializer()), registry.profiles))
            put("current", registry.current.id)
            put("pinSet", registry.state.value.pinSet)
        }
        "current" -> buildJsonObject {
            put("profile", encode(Profile.serializer(), registry.current))
            put("pinSet", registry.state.value.pinSet)
        }
        "switch" -> switch(args)
        "create" -> {
            val draft = draft(args, ProfileDraft(name = args.text("name")))
            registry.requireParent(args)
            saved(registry.create(draft))
        }
        "update" -> {
            val id = args.text("id")
            val existing = registry.find(id) ?: refuse(ErrorCode.NOT_FOUND, EditRefusal.UNKNOWN_PROFILE.message)
            val draft = draft(args, ProfileDraft(existing.name, existing.kind, existing.allowedApps, existing.dailyLimitMinutes))
            registry.requireParent(args)
            saved(registry.update(id, draft))
        }
        "delete" -> {
            val id = args.text("id")
            registry.requireParent(args)
            saved(registry.delete(id))
        }
        "setPin" -> setPin(caller, args)
        else -> refuse(ErrorCode.NOT_FOUND, "profiles has no $action")
    }

    private fun switch(args: JsonObject): JsonElement =
        when (val result = registry.switchTo(args.text("id"), args.pin())) {
            SwitchResult.UnknownProfile -> refuse(ErrorCode.NOT_FOUND, EditRefusal.UNKNOWN_PROFILE.message)
            is SwitchResult.Switched -> buildJsonObject {
                put("switched", true)
                put("profile", encode(Profile.serializer(), result.profile))
            }
            is SwitchResult.Refused -> buildJsonObject {
                put("switched", false)
                when (val check = result.check) {
                    PinCheck.Passed, PinCheck.Required -> put("reason", "pinRequired")
                    is PinCheck.Wrong -> {
                        put("reason", "wrongPin")
                        put("attemptsLeft", check.attemptsLeft)
                    }
                    is PinCheck.Locked -> {
                        put("reason", "locked")
                        put("lockedUntilMs", check.untilMs)
                    }
                }
            }
        }

    /** The TV's owner may replace a forgotten PIN. Anyone else has to know the current one. */
    private fun setPin(caller: Caller, args: JsonObject): JsonElement {
        val newPin = args.pin() ?: bad("pin is required")
        val currentPin = args.pin("currentPin")
        val change = when {
            currentPin == null && caller.role == DeviceRole.OWNER -> registry.resetPin(newPin)
            else -> registry.setPin(newPin, currentPin)
        }
        when (change) {
            PinChange.Changed -> Unit
            PinChange.BadPin -> bad("A PIN is 4 to 8 digits")
            is PinChange.Refused -> requirePassed(change.check)
        }
        return buildJsonObject { put("pinSet", true) }
    }

    private fun draft(args: JsonObject, base: ProfileDraft): ProfileDraft {
        val kind = args.optionalText("kind")?.let { name ->
            ProfileKind.entries.firstOrNull { it.name == name } ?: bad("kind must be STANDARD or KIDS")
        }
        val apps = args.optionalList("allowedApps", MAX_ALLOWED_APPS)?.map { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: bad("allowedApps must be a list of package names")
        }
        return base.copy(
            name = args.optionalText("name") ?: base.name,
            kind = kind ?: base.kind,
            allowedApps = apps?.toSet() ?: base.allowedApps,
            dailyLimitMinutes = when {
                "dailyLimitMinutes" in args -> args.optionalInt("dailyLimitMinutes", Int.MIN_VALUE..Int.MAX_VALUE)
                else -> base.dailyLimitMinutes
            },
        )
    }

    private fun saved(edit: ProfileEdit): JsonElement = when (edit) {
        is ProfileEdit.Saved -> buildJsonObject { put("profile", encode(Profile.serializer(), edit.profile)) }
        is ProfileEdit.Refused -> refuse(
            if (edit.reason == EditRefusal.UNKNOWN_PROFILE) ErrorCode.NOT_FOUND else ErrorCode.BAD_REQUEST,
            edit.reason.message,
        )
    }
}
