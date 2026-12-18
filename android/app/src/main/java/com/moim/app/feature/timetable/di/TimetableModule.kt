package com.moim.app.feature.timetable.di

import com.moim.app.core.supabase.SupabaseConfig
import com.moim.app.feature.timetable.data.FakeTimetableRepository
import com.moim.app.feature.timetable.data.SupabaseTimetableRepository
import com.moim.app.feature.timetable.domain.TimetableRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Provider
import javax.inject.Singleton

/** 시간표 저장소: Supabase 키가 있으면 Supabase 구현, 없으면 가짜(Fake) 구현 */
@Module
@InstallIn(SingletonComponent::class)
object TimetableModule {
    @Provides
    @Singleton
    fun provideTimetableRepository(
        fake: Provider<FakeTimetableRepository>,
        supabase: Provider<SupabaseTimetableRepository>,
    ): TimetableRepository = if (SupabaseConfig.isConfigured) supabase.get() else fake.get()
}
