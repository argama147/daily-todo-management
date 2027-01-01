package com.argama147.todaytodo.feature.tasks

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import javax.inject.Inject
import kotlin.time.Clock

/** 端末の今日の日付とタイムゾーン。期限別の区分は、これで決まる（Q2） */
data class DeviceDate(val today: LocalDate, val timeZone: TimeZone)

fun interface DeviceDateSource {
    fun current(): DeviceDate
}

internal class SystemDeviceDateSource @Inject constructor() : DeviceDateSource {
    override fun current(): DeviceDate {
        val timeZone = TimeZoneContext.System.currentTimeZone()
        return DeviceDate(Clock.System.todayIn(timeZone), timeZone)
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal interface DeviceDateModule {
    @Binds
    fun deviceDateSource(source: SystemDeviceDateSource): DeviceDateSource
}
