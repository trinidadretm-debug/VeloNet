package com.velonet.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import com.velonet.app.data.local.AppDatabase
import com.velonet.app.data.local.TestResultDao
import com.velonet.app.data.repository.HistoryRepositoryImpl
import com.velonet.app.data.repository.NetworkInfoRepositoryImpl
import com.velonet.app.data.repository.SettingsRepositoryImpl
import com.velonet.app.domain.repository.HistoryRepository
import com.velonet.app.domain.repository.NetworkInfoRepository
import com.velonet.app.domain.repository.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

/** Cliente OkHttp configurado específicamente para medir. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SpeedTestClient

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "velonet_settings")

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    /**
     * - Sin caché: cada byte viene de la red.
     * - HTTP/2 activado (con HTTP/1.1 de respaldo).
     * - Timeouts amplios para conexiones lentas; sin límite de duración total por llamada
     *   (el motor corta por tiempo).
     * - "Accept-Encoding: identity": evita el gzip transparente de OkHttp, que inflaría
     *   los bytes contados al descomprimir.
     * - Sin reintentos automáticos: un reintento duplicaría bytes contados.
     */
    @Provides
    @Singleton
    @SpeedTestClient
    fun provideSpeedTestClient(): OkHttpClient = OkHttpClient.Builder()
        .cache(null)
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(true)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("Cache-Control", "no-cache, no-store")
                    .header("Pragma", "no-cache")
                    .header("Accept-Encoding", "identity")
                    .header("User-Agent", "VeloNet-Android/1.0")
                    .build()
            )
        }
        .build()
}

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "velonet.db").build()

    @Provides
    fun provideDao(db: AppDatabase): TestResultDao = db.testResultDao()

    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> = context.dataStore
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds abstract fun bindHistory(impl: HistoryRepositoryImpl): HistoryRepository
    @Binds abstract fun bindSettings(impl: SettingsRepositoryImpl): SettingsRepository
    @Binds abstract fun bindNetworkInfo(impl: NetworkInfoRepositoryImpl): NetworkInfoRepository
}
