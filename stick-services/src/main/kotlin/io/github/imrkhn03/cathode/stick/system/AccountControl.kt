package io.github.imrkhn03.cathode.stick.system

import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.provider.Settings
import io.github.imrkhn03.cathode.stick.core.accountTypeWords

data class AccountGroup(val type: String, val label: String, val names: List<String>)

class AccountControl(private val context: Context) {
    private val accounts = AccountManager.get(context)

    fun groups(): List<AccountGroup> {
        val found = try {
            accounts.accounts
        } catch (_: SecurityException) {
            emptyArray()
        }
        return found.groupBy { it.type }
            .map { (type, entries) -> AccountGroup(type, label(type), entries.map { it.name }.sorted()) }
            .sortedBy { it.label.lowercase() }
    }

    fun addGoogleIntent(): Intent =
        Intent(Settings.ACTION_ADD_ACCOUNT).putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf(GOOGLE))

    fun addAnyIntent(): Intent = Intent(Settings.ACTION_ADD_ACCOUNT)

    fun manageIntent(): Intent = Intent(Settings.ACTION_SYNC_SETTINGS)

    private fun label(type: String): String {
        val known = accountTypeWords(type)
        if (known != type) return known
        val authenticator = accounts.authenticatorTypes.firstOrNull { it.type == type } ?: return type
        return try {
            context.packageManager.getResourcesForApplication(authenticator.packageName).getString(authenticator.labelId)
        } catch (_: PackageManager.NameNotFoundException) {
            type
        } catch (_: Resources.NotFoundException) {
            type
        }
    }

    private companion object {
        const val GOOGLE = "com.google"
    }
}
