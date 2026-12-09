package com.spendchecker.app.di

import com.spendchecker.core.data.TransactionRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Lets instrumented tests reach the app's repository. Debug builds only: not in the release APK. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DebugEntryPoints {
    fun repository(): TransactionRepository
}
