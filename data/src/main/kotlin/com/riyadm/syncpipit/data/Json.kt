package com.riyadm.syncpipit.data

import kotlinx.serialization.json.Json

/** Tolerates files written by newer and older versions: unknown keys are ignored, missing ones get their default. */
internal val AppJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
}
