package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class RoutinesFeature(
    private val routines: RoutineStore,
    private val engine: RoutineEngine,
    private val sleep: SleepTimer,
    private val idle: Stored<IdleSettings>,
    private val clock: WallClock,
) : Feature {
    override val name = "routines"

    override val events: Flow<FeatureEvent> = merge(
        routines.routines.drop(1).map { changed("routines", "routines", encode(it)) },
        engine.reports.map { changed("run", "report", AutomationJson.encodeToJsonElement(RunReport.serializer(), it)) },
        sleep.state.drop(1).map { changed("sleep", "sleep", encode(it)) },
        idle.value.drop(1).map { changed("idle", "idle", encode(it)) },
    )

    override fun permission(action: String): Permission? = when (action) {
        "list", "sleep.status", "idle.get" -> Permission.READ
        "run", "sleep.start", "sleep.extend", "sleep.cancel" -> Permission.POWER
        "save", "delete", "idle.set" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "list" -> buildJsonObject {
            val all = routines.routines.value
            put("routines", encode(all))
            put("nextRuns", buildJsonObject { all.forEach { routine -> engine.nextRunMs(routine)?.let { put(routine.name, it) } } })
        }
        "save" -> AutomationJson.encodeToJsonElement(Routine.serializer(), save(args))
        "delete" -> {
            val name = args.string("name")
            if (!routines.delete(name)) throw noRoutine(name)
            buildJsonObject { put("deleted", name) }
        }
        "run" -> {
            val (routine, cause) = wanted(args)
            if (!engine.start(routine, cause)) {
                throw FeatureException(ErrorCode.UNAVAILABLE, "${routine.name} is already running")
            }
            buildJsonObject { put("started", routine.name) }
        }
        "sleep.start" -> {
            sleep.start(args.int("minutes", SLEEP_MINUTES) * MINUTE_MS)
            encode(sleep.state.value)
        }
        "sleep.extend" -> {
            if (!sleep.extend(args.int("minutes", SLEEP_MINUTES) * MINUTE_MS)) {
                throw FeatureException(ErrorCode.UNAVAILABLE, "No sleep timer is running")
            }
            encode(sleep.state.value)
        }
        "sleep.cancel" -> {
            sleep.cancel()
            encode(sleep.state.value)
        }
        "sleep.status" -> encode(sleep.state.value)
        "idle.get" -> encode(idle.value.value)
        "idle.set" -> encode(setIdle(args))
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "routines has no $action")
    }

    private fun save(args: JsonObject): Routine {
        val given = args["routine"] ?: throw badRequest("routine is missing")
        return try {
            routines.save(AutomationJson.decodeFromJsonElement(Routine.serializer(), given))
        } catch (e: InvalidRoutineException) {
            throw badRequest(e.message.orEmpty())
        } catch (_: SerializationException) {
            throw badRequest("That is not a routine")
        }
    }

    private fun wanted(args: JsonObject): Pair<Routine, RunCause> {
        val name = args.optionalString("name")
        val phrase = args.optionalString("phrase")
        return when {
            name != null -> (routines.find(name) ?: throw noRoutine(name)) to RunCause.MANUAL
            phrase != null -> (routines.byPhrase(phrase) ?: throw FeatureException(ErrorCode.NOT_FOUND, "No routine answers to \"$phrase\"")) to
                RunCause.PHRASE
            else -> throw badRequest("name or phrase is missing")
        }
    }

    /** A key left out keeps its value. A key given as null switches that step off. */
    private fun setIdle(args: JsonObject): IdleSettings {
        val current = AutomationJson.encodeToJsonElement(IdleSettings.serializer(), idle.value.value) as JsonObject
        return try {
            idle.set(AutomationJson.decodeFromJsonElement(IdleSettings.serializer(), JsonObject(current + args)))
        } catch (_: SerializationException) {
            throw badRequest("Idle times must be whole minutes or null")
        } catch (e: IllegalArgumentException) {
            throw badRequest(e.message.orEmpty())
        }
    }

    private fun noRoutine(name: String) = FeatureException(ErrorCode.NOT_FOUND, "There is no routine named $name")

    private fun encode(all: List<Routine>): JsonElement = AutomationJson.encodeToJsonElement(ListSerializer(Routine.serializer()), all)

    private fun encode(settings: IdleSettings): JsonElement = AutomationJson.encodeToJsonElement(IdleSettings.serializer(), settings)

    private fun encode(state: SleepTimerState): JsonElement = buildJsonObject {
        put("running", state.endsAtMs != null)
        put("endsAtMs", state.endsAtMs)
        put("remainingMs", state.endsAtMs?.let { (it - clock.nowMs()).coerceAtLeast(0) })
        put("fading", state.fading)
    }

    private companion object {
        val SLEEP_MINUTES = 1..720
    }
}
