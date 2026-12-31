package com.riyadm.syncpipit.shortcut

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.riyadm.syncpipit.MainActivity
import com.riyadm.syncpipit.nav.Route
import kotlinx.serialization.json.Json

/** Opens a screen from a notification, widget or shortcut. The main activity reads the extra. */
object AppLinks {
    private const val EXTRA_ROUTE = "com.riyadm.syncpipit.ROUTE"

    fun open(context: Context, route: Route): Intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_VIEW)
        .putExtra(EXTRA_ROUTE, encode(route))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun pendingOpen(context: Context, route: Route): PendingIntent = PendingIntent.getActivity(
        context,
        encode(route).hashCode(),
        open(context, route),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun encode(route: Route) = Json.encodeToString(Route.serializer(), route)
}
