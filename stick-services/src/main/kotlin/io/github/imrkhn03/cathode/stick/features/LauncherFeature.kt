package io.github.imrkhn03.cathode.stick.features

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.stick.StickRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Lets a remote jump to one of the TV's own screens from wherever the TV is. */
internal class LauncherFeature(private val runtime: StickRuntime) : Feature {
    override val name = "launcher"

    override fun permission(action: String): Permission? = if (action == "settings") Permission.NAVIGATE else null

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement {
        val shown = withContext(Dispatchers.Main) {
            runtime.launcher.settings()
            runtime.displays.showLauncher()
        }
        if (!shown) throw FeatureException(ErrorCode.UNAVAILABLE, "The TV could not show its settings")
        return buildJsonObject { put("opened", "settings") }
    }
}
