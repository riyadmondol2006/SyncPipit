package com.riyadm.syncpipit.ui.accounts

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import com.riyadm.syncpipit.R
import com.riyadm.syncpipit.nav.Navigator
import com.riyadm.syncpipit.nav.Route

/** How to register an own OAuth client with a service. */
data class OwnClientGuide(val reason: Int, val steps: Int, val console: String?, val redirect: String? = null, val scopes: List<String> = emptyList(), val hint: Int? = null)

private const val LOCALHOST = "http://localhost:53682/"
private const val LOOPBACK = "http://127.0.0.1:53682/"

fun ownClientGuide(providerId: String): OwnClientGuide = when (providerId) {
    // A desktop client needs no redirect address.
    "gdrive" -> OwnClientGuide(
        R.string.own_client_why_google, R.string.own_client_steps_google, "https://console.cloud.google.com/projectcreate",
        scopes = listOf("https://www.googleapis.com/auth/drive", "https://www.googleapis.com/auth/docs", "https://www.googleapis.com/auth/drive.metadata.readonly"),
        hint = R.string.own_client_hint_google,
    )
    "onedrive", "sharepoint" -> OwnClientGuide(
        R.string.own_client_why, R.string.own_client_steps_microsoft, "https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade", LOCALHOST,
        listOf("Files.Read", "Files.ReadWrite", "Files.Read.All", "Files.ReadWrite.All", "Sites.Read.All", "User.Read", "offline_access"),
    )
    "dropbox" -> OwnClientGuide(
        R.string.own_client_why, R.string.own_client_steps_dropbox, "https://www.dropbox.com/developers/apps/create", LOCALHOST,
        listOf("account_info.read", "files.metadata.read", "files.metadata.write", "files.content.read", "files.content.write", "sharing.read", "sharing.write"),
    )
    // Which of the two loopback spellings a service expects is fixed in the engine.
    "box", "yandex", "premiumizeme", "hidrive" -> OwnClientGuide(R.string.own_client_why, R.string.own_client_steps_other, null, LOOPBACK)
    else -> OwnClientGuide(R.string.own_client_why, R.string.own_client_steps_other, null, LOCALHOST)
}

/** Texts that the engine module names in its catalogue. An unknown name shows as words instead of failing. */
@SuppressLint("DiscouragedApi")
@Composable
fun engineText(name: String, fallback: String): String {
    val resources = LocalResources.current
    val id = resources.getIdentifier(name, "string", resources.getResourcePackageName(R.string.app_name))
    return if (id != 0) resources.getString(id) else fallback.removePrefix("ui.").replace('_', ' ').replaceFirstChar(Char::titlecase)
}

/** Whether these screens were opened from the introduction, which then goes on. */
val Navigator.isInOnboarding: Boolean get() = root == Route.Onboarding
