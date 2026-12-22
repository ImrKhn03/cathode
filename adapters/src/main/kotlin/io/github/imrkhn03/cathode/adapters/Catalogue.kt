package io.github.imrkhn03.cathode.adapters

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

class AdapterFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The adapters and store collections in force: the built-ins with every accepted override applied. */
data class Catalogue(
    val adapters: List<AppAdapter>,
    val collections: List<StoreCollection> = emptyList(),
) {
    private val byPackage: Map<String, AppAdapter> =
        adapters.flatMap { adapter -> adapter.packages.map { it to adapter } }.toMap()

    /** Finds an app by its package or by the package of one of its other builds. */
    fun find(packageName: String): AppAdapter? = byPackage[packageName]

    val listed: List<AppAdapter> get() = adapters.filter { it.store != null }
}

data class OverrideSource(val name: String, val text: String)

data class OverrideError(val source: String, val message: String)

data class LoadedCatalogue(val catalogue: Catalogue, val errors: List<OverrideError>)

object AdapterLoader {
    private const val BUILT_IN_RESOURCE = "/io/github/imrkhn03/cathode/adapters/builtin.json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        prettyPrint = true
    }

    /** Throws [AdapterFormatException] when the text is not a usable bundle. */
    fun parse(text: String): AdapterBundle {
        val bundle = try {
            val tree = json.parseToJsonElement(text) as? JsonObject ?: fail("A bundle must be a JSON object")
            val version = (tree["version"] as? JsonPrimitive)?.intOrNull ?: fail("A bundle must say its version")
            if (version > ADAPTER_FORMAT_VERSION) fail("Bundle version $version needs a newer Cathode")
            if (version < 1) fail("Bundle version $version is not valid")
            json.decodeFromJsonElement(AdapterBundle.serializer(), tree)
        } catch (e: SerializationException) {
            throw AdapterFormatException("Unreadable bundle: ${e.message?.lineSequence()?.firstOrNull().orEmpty()}", e)
        } catch (e: IllegalArgumentException) {
            throw AdapterFormatException("Unreadable bundle: ${e.message?.lineSequence()?.firstOrNull().orEmpty()}", e)
        }
        bundle.validate()
        return bundle
    }

    fun encode(bundle: AdapterBundle): String = json.encodeToString(AdapterBundle.serializer(), bundle)

    fun builtIn(): Catalogue {
        val text = checkNotNull(AdapterLoader::class.java.getResourceAsStream(BUILT_IN_RESOURCE)) {
            "The built-in adapter bundle is missing"
        }.use { it.readBytes().decodeToString() }
        val bundle = parse(text)
        return Catalogue(bundle.adapters, bundle.collections).also { it.validate() }
    }

    /**
     * Applies each override in turn, later ones over earlier ones. An override that cannot be used
     * is reported and skipped, so the catalogue returned always works.
     */
    fun load(overrides: List<OverrideSource> = emptyList(), builtIn: Catalogue = builtIn()): LoadedCatalogue {
        val errors = mutableListOf<OverrideError>()
        val catalogue = overrides.fold(builtIn) { current, source ->
            try {
                current.overriddenBy(parse(source.text))
            } catch (e: AdapterFormatException) {
                errors += OverrideError(source.name, e.message.orEmpty())
                current
            }
        }
        return LoadedCatalogue(catalogue, errors)
    }
}

internal fun Catalogue.overriddenBy(bundle: AdapterBundle): Catalogue {
    val merged = Catalogue(
        adapters = replaceBy(adapters, bundle.adapters) { it.packageName },
        collections = replaceBy(collections, bundle.collections) { it.id },
    )
    merged.validate()
    return merged
}

private fun <T> replaceBy(base: List<T>, overrides: List<T>, key: (T) -> String): List<T> {
    val replacements = overrides.associateBy(key)
    val known = base.map(key).toSet()
    return base.map { replacements[key(it)] ?: it } + overrides.filterNot { key(it) in known }
}

internal fun fail(message: String): Nothing = throw AdapterFormatException(message)
