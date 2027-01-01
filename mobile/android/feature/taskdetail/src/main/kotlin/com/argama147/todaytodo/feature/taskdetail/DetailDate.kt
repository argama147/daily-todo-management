package com.argama147.todaytodo.feature.taskdetail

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

/** 端末の今日の日付とタイムゾーン（Q2） */
data class DetailDate(val today: LocalDate, val timeZone: TimeZone)

fun interface DetailDateSource {
    fun current(): DetailDate
}

internal class SystemDetailDateSource @Inject constructor() : DetailDateSource {
    override fun current(): DetailDate {
        val timeZone = TimeZoneContext.System.currentTimeZone()
        return DetailDate(Clock.System.todayIn(timeZone), timeZone)
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal interface DetailDateModule {
    @Binds
    fun detailDateSource(source: SystemDetailDateSource): DetailDateSource
}
