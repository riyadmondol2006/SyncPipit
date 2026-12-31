package com.riyadm.syncpipit.nav

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequestedRouteTest {
    private fun request(route: Route) = requestedRoute(Json.encodeToString(Route.serializer(), route), listOf("smb"))

    @Test fun `our own routes arrive unchanged`() {
        for (route in listOf(Route.Home, Route.PairDetail("p"), Route.RunDetail(7), Route.Connect("smb", "a"))) assertEquals(route, request(route))
    }

    @Test fun `what other apps make up is ignored`() {
        for (extra in listOf(null, "", "{", "7", "{}", """{"type":"java.io.File"}""")) assertNull(extra, requestedRoute(extra, listOf("smb")))
        assertNull("the screen of an unknown service cannot be shown", request(Route.Connect("x")))
    }
}
