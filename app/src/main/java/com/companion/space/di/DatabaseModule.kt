package com.companion.space.di

import android.content.Context
import androidx.room.Room
import com.companion.space.core.database.AnniversaryDao
import com.companion.space.core.database.CompanionDatabase
import com.companion.space.core.database.DiaryEntryDao
import com.companion.space.core.database.GameStatsDao
import com.companion.space.core.database.GeofenceEventDao
import com.companion.space.core.database.LocalBookDao
import com.companion.space.core.database.LocationTrailDao
import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.PendingTravelEventDao
import com.companion.space.core.database.SavedPlaceDao
import com.companion.space.core.database.WatchResumeDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideCompanionDatabase(
        @ApplicationContext context: Context,
    ): CompanionDatabase = Room.databaseBuilder(
        context,
        CompanionDatabase::class.java,
        CompanionDatabase.DATABASE_NAME,
    )
        .addMigrations(
            CompanionDatabase.MIGRATION_1_2,
            CompanionDatabase.MIGRATION_2_3,
            CompanionDatabase.MIGRATION_3_4,
            CompanionDatabase.MIGRATION_4_5,
            CompanionDatabase.MIGRATION_5_6,
            CompanionDatabase.MIGRATION_6_7,
            CompanionDatabase.MIGRATION_7_8,
            CompanionDatabase.MIGRATION_8_9,
        )
        .build()

    @Provides
    fun provideSavedPlaceDao(db: CompanionDatabase): SavedPlaceDao = db.savedPlaceDao()

    @Provides
    fun provideLocationTrailDao(db: CompanionDatabase): LocationTrailDao = db.locationTrailDao()

    @Provides
    fun provideDiaryEntryDao(db: CompanionDatabase): DiaryEntryDao = db.diaryEntryDao()

    @Provides
    fun provideAnniversaryDao(db: CompanionDatabase): AnniversaryDao = db.anniversaryDao()

    @Provides
    fun provideGameStatsDao(db: CompanionDatabase): GameStatsDao = db.gameStatsDao()

    @Provides
    fun provideWatchResumeDao(db: CompanionDatabase): WatchResumeDao = db.watchResumeDao()

    @Provides
    fun provideLocalBookDao(db: CompanionDatabase): LocalBookDao = db.localBookDao()

    @Provides
    fun provideMomentHistoryDao(db: CompanionDatabase): MomentHistoryDao = db.momentHistoryDao()

    @Provides
    fun provideGeofenceEventDao(db: CompanionDatabase): GeofenceEventDao = db.geofenceEventDao()

    @Provides
    fun providePendingTravelEventDao(db: CompanionDatabase): PendingTravelEventDao = db.pendingTravelEventDao()
}
