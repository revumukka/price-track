package com.revanthmukka.pricetrack.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.work.WorkManager
import com.revanthmukka.pricetrack.BuildConfig
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.net.HttpFetcher
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
  @Provides
  @Singleton
  fun database(
    @ApplicationContext context: Context,
  ): AppDatabase =
    Room
      .databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
      // Explicit migrations only (no destructive fallback): upgrades keep every receipt.
      .addMigrations(*AppDatabase.MIGRATIONS)
      // Fresh installs start with the default "Primary" account; upgrades get it from MIGRATION_1_2.
      .addCallback(
        object : RoomDatabase.Callback() {
          override fun onCreate(db: SupportSQLiteDatabase) {
            AppDatabase.insertDefaultAccount(db)
          }
        },
      ).build()

  @Provides
  fun clock(): Clock = Clock.systemDefaultZone()

  @Provides
  @Singleton
  fun okHttp(
    @ApplicationContext context: Context,
  ): OkHttpClient =
    OkHttpClient
      .Builder()
      // Disk cache: the feed is revalidated with ETag / If-Modified-Since and scans are never fetched twice.
      .cache(Cache(File(context.cacheDir, "http"), HTTP_CACHE_BYTES))
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .callTimeout(90, TimeUnit.SECONDS)
      .followRedirects(true)
      .addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
      }.build()

  private val USER_AGENT = HttpFetcher.userAgent(BuildConfig.VERSION_NAME)
  private const val HTTP_CACHE_BYTES = 30L * 1024 * 1024

  @Provides
  fun workManager(
    @ApplicationContext context: Context,
  ): WorkManager = WorkManager.getInstance(context)

  @Provides
  @Singleton
  @ApplicationScope
  fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
