package io.github.imrkhn03.cathode.stick.system

import android.Manifest
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import android.text.format.DateFormat
import io.github.imrkhn03.cathode.stick.core.ZoneOption
import java.lang.reflect.InvocationTargetException
import java.util.Locale
import java.util.TimeZone

data class ClockState(
    val automaticTime: Boolean,
    val automaticZone: Boolean,
    val zone: ZoneOption,
    val twentyFourHour: Boolean,
    val language: String,
)

data class LanguageOption(val tag: String, val name: String)

class ClockControl(private val context: Context, private val owner: OwnerPolicy, private val settings: SettingsAccess) {
    val languages: List<LanguageOption> = LANGUAGE_TAGS.map { tag ->
        val locale = Locale.forLanguageTag(tag)
        LanguageOption(tag, locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) })
    }

    fun state(): ClockState {
        val zone = TimeZone.getDefault()
        val locale = context.resources.configuration.locales[0]
        return ClockState(
            automaticTime = settings.global(Settings.Global.AUTO_TIME) == ON,
            automaticZone = settings.global(Settings.Global.AUTO_TIME_ZONE) == ON,
            zone = ZoneOption(zone.id, zone.getOffset(System.currentTimeMillis()) / MINUTE_MS),
            twentyFourHour = DateFormat.is24HourFormat(context),
            language = locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) },
        )
    }

    fun zones(): List<ZoneOption> {
        val now = System.currentTimeMillis()
        return TimeZone.getAvailableIDs().map { ZoneOption(it, TimeZone.getTimeZone(it).getOffset(now) / MINUTE_MS) }
    }

    fun setAutomaticTime(on: Boolean): String? = switch(Settings.Global.AUTO_TIME, on) { admin ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setAutoTimeEnabled(admin, on) else legacy(admin, Settings.Global.AUTO_TIME, on)
    }

    fun setAutomaticZone(on: Boolean): String? = switch(Settings.Global.AUTO_TIME_ZONE, on) { admin ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setAutoTimeZoneEnabled(admin, on)
        } else {
            legacy(admin, Settings.Global.AUTO_TIME_ZONE, on)
        }
    }

    /** Android refuses a manual zone while it is choosing the zone itself, so that is switched off first. */
    fun setZone(id: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return "Choosing the time zone from here needs Android 9 or newer."
        setAutomaticZone(false)?.let { return it }
        var accepted = false
        val refused = owner.attempt { admin -> accepted = setTimeZone(admin, id) }
        return refused ?: if (accepted) null else "Android did not accept $id."
    }

    fun setTwentyFourHour(on: Boolean): String? =
        if (settings.putSystem(Settings.System.TIME_12_24, if (on) "24" else "12")) null else NO_SECURE_SETTINGS

    /** There is no Device Owner call for the language; the one Android's own screen makes needs CHANGE_CONFIGURATION from adb. */
    @SuppressLint("PrivateApi")
    fun setLanguage(tag: String): String? {
        if (context.checkSelfPermission(Manifest.permission.CHANGE_CONFIGURATION) != PackageManager.PERMISSION_GRANTED) {
            return "Changing the language from here needs one more grant from a computer: " +
                "adb shell pm grant ${context.packageName} android.permission.CHANGE_CONFIGURATION"
        }
        return try {
            Class.forName("com.android.internal.app.LocalePicker")
                .getMethod("updateLocales", LocaleList::class.java)
                .invoke(null, LocaleList.forLanguageTags(tag))
            null
        } catch (e: InvocationTargetException) {
            "Android refused: ${e.targetException.message ?: "no reason given"}"
        } catch (_: ReflectiveOperationException) {
            "This Android build keeps the language for its own screen."
        }
    }

    fun languageIntent(): Intent = Intent(Settings.ACTION_LOCALE_SETTINGS)

    private inline fun switch(setting: String, on: Boolean, asOwner: DevicePolicyManager.(ComponentName) -> Unit): String? = when {
        owner.isOwner -> owner.attempt(asOwner)
        settings.putGlobal(setting, if (on) ON else OFF) -> null
        else -> NOT_OWNER
    }

    private fun DevicePolicyManager.legacy(admin: ComponentName, setting: String, on: Boolean) {
        @Suppress("DEPRECATION")
        setGlobalSetting(admin, setting, if (on) ON else OFF)
    }

    private companion object {
        const val ON = "1"
        const val OFF = "0"
        const val MINUTE_MS = 60_000
        val LANGUAGE_TAGS = listOf(
            "en-US", "en-GB", "en-IN", "hi-IN", "bn-IN", "ta-IN", "te-IN", "mr-IN", "ur-PK", "es-ES", "es-US",
            "pt-BR", "pt-PT", "fr-FR", "de-DE", "it-IT", "nl-NL", "pl-PL", "tr-TR", "ru-RU", "uk-UA", "ar-SA",
            "id-ID", "vi-VN", "th-TH", "ja-JP", "ko-KR", "zh-Hans-CN", "zh-Hant-TW",
        )
    }
}
