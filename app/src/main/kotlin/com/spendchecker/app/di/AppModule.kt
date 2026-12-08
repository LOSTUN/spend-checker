package com.spendchecker.app.di

import android.content.Context
import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.data.DatabaseKeyManager
import com.spendchecker.core.data.SpendDatabase
import com.spendchecker.core.data.TransactionRepository
import com.spendchecker.core.parsing.SmsPipeline
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun database(@ApplicationContext ctx: Context): SpendDatabase =
        SpendDatabase.openEncrypted(ctx, DatabaseKeyManager(ctx).getOrCreatePassphrase())

    @Provides @Singleton
    fun repository(db: SpendDatabase): TransactionRepository = TransactionRepository(db)

    @Provides @Singleton
    fun pipeline(): SmsPipeline = SmsPipeline()

    /** Dictionary-only until the MiniLM model ships in Weekend 3 (then pass an EmbeddingCategorizer). */
    @Provides @Singleton
    fun categorizer(): Categorizer = Categorizer(MerchantDictionary.loadDefault(), model = null)
}
