package app.clearsms.di

import app.clearsms.data.cleanup.MlKitCleanupAiAssistant
import app.clearsms.domain.cleanup.CleanupAiAssistant
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Hilt binding for the optional on-device cleanup assistant. */
@Module
@InstallIn(SingletonComponent::class)
internal interface CleanupModule {
    @Binds
    @Singleton
    fun bindCleanupAiAssistant(impl: MlKitCleanupAiAssistant): CleanupAiAssistant
}
