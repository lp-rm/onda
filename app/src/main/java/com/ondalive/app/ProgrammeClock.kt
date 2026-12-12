package com.ondalive.app

internal fun List<Programme>.currentProgramme(nowMillis: Long): Programme? =
    firstOrNull { nowMillis >= it.startMillis && nowMillis < it.endMillis }

internal fun List<Programme>.nextProgramme(nowMillis: Long): Programme? =
    firstOrNull { it.startMillis > nowMillis }
