package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

fun interface InstalledAppsSource {
    suspend fun installedApps(): List<InstalledApp>
}

fun interface AppInstaller {
    /** Starts installing [packageName] by [route]. False when the TV cannot start it. */
    suspend fun install(packageName: String, route: InstallRoute): Boolean
}

@Serializable
data class LayoutView(val layout: UserLayout, val tabs: List<TabPage>)

@Serializable
data class InstallStarted(val packageName: String, val install: InstallRoute)

/** [catalogue] is asked on every call, so a freshly pulled override shows up without a restart. */
class StoreFeature(
    private val catalogue: () -> Catalogue,
    private val installedApps: InstalledAppsSource,
    private val installer: AppInstaller,
    private val layouts: UserLayoutStore,
) : Feature {
    override val name = "store"

    override fun permission(action: String): Permission? = when (action) {
        COLLECTIONS, APP, SEARCH, UPDATES, LAYOUT_GET -> Permission.READ
        LAYOUT_SET, INSTALL -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        COLLECTIONS -> buildJsonObject {
            put("collections", json.encodeToJsonElement(COLLECTIONS_SERIALIZER, catalogue().storeCollections(installedApps.installedApps())))
        }
        APP -> {
            val packageName = args.string("packageName")
            val page = catalogue().appPage(packageName, installedApps.installedApps())
                ?: throw FeatureException(ErrorCode.NOT_FOUND, "The Store has no $packageName")
            json.encodeToJsonElement(AppPage.serializer(), page)
        }
        SEARCH -> json.encodeToJsonElement(
            StoreSearch.serializer(),
            catalogue().searchStore(args.string("query"), installedApps.installedApps()),
        )
        UPDATES -> buildJsonObject {
            put("updates", json.encodeToJsonElement(UPDATES_SERIALIZER, catalogue().storeUpdates(installedApps.installedApps())))
        }
        LAYOUT_GET -> layoutView()
        LAYOUT_SET -> {
            val layout = args["layout"] ?: throw FeatureException(ErrorCode.BAD_REQUEST, "layout is missing")
            try {
                layouts.set(UserLayouts.parse(layout))
            } catch (e: LayoutFormatException) {
                throw FeatureException(ErrorCode.BAD_REQUEST, e.message.orEmpty())
            }
            layoutView()
        }
        INSTALL -> {
            val packageName = args.string("packageName")
            val adapter = catalogue().find(packageName)
            val route = adapter?.store?.install ?: throw FeatureException(ErrorCode.NOT_FOUND, "The Store has no $packageName")
            if (!installer.install(adapter.packageName, route)) {
                throw FeatureException(ErrorCode.UNAVAILABLE, "The TV cannot install ${adapter.name} right now")
            }
            json.encodeToJsonElement(InstallStarted.serializer(), InstallStarted(adapter.packageName, route))
        }
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "The Store has no $action")
    }

    private suspend fun layoutView(): JsonElement {
        val layout = layouts.layout.value
        val apps = installedApps.installedApps().map { it.entry }
        return json.encodeToJsonElement(LayoutView.serializer(), LayoutView(layout, arrangeTabs(apps, catalogue(), layout)))
    }

    private fun JsonObject.string(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw FeatureException(ErrorCode.BAD_REQUEST, "$key must be a string")

    private companion object {
        const val COLLECTIONS = "collections"
        const val APP = "app"
        const val SEARCH = "search"
        const val UPDATES = "updates"
        const val LAYOUT_GET = "layout.get"
        const val LAYOUT_SET = "layout.set"
        const val INSTALL = "install"

        val json = Json { encodeDefaults = true }
        val COLLECTIONS_SERIALIZER = ListSerializer(CollectionView.serializer())
        val UPDATES_SERIALIZER = ListSerializer(AppUpdate.serializer())
    }
}
