package com.example.notifications

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.remote.FirestoreAstroRepository
import com.example.data.remote.unwrapFirestoreException
import com.example.data.repository.ThemePreferencesRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class WeeklyLowStockWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "WeeklyLowStockWorker"
        private const val MAX_RETRY_ATTEMPTS = 3
    }

    override suspend fun doWork(): Result {
        val prefs = ThemePreferencesRepository(applicationContext)
        val notificationsEnabled = runCatching {
            prefs.lowStockNotificationsEnabled.first()
        }.getOrDefault(true)
        if (!notificationsEnabled) {
            return Result.success()
        }

        if (!LowStockNotificationHelper.hasPermission(applicationContext)) {
            return Result.success()
        }

        val firebaseInitialized = runCatching {
            FirebaseApp.getApps(applicationContext).isNotEmpty() || FirebaseApp.initializeApp(applicationContext) != null
        }.getOrDefault(false)
        if (!firebaseInitialized) {
            return Result.success()
        }

        return try {
            val repository = FirestoreAstroRepository(applicationContext)
            val fetchResult = repository.fetchLowStockProductsOnce()

            fetchResult.fold(
                onSuccess = { lowStock ->
                    if (lowStock == null) {
                        // Usuário desconectado ou sem casa ativa no momento.
                        Result.success()
                    } else if (lowStock.isEmpty()) {
                        LowStockNotificationHelper.cancelLowStockReminder(applicationContext)
                        prefs.clearLowStockNotificationRecord()
                        Result.success()
                    } else {
                        val sent = LowStockNotificationHelper.showLowStockReminder(
                            context = applicationContext,
                            lowStockProducts = lowStock
                        )
                        if (sent) {
                            prefs.saveLowStockNotificationRecord(
                                signature = LowStockReminderPolicy.buildSignature(lowStock),
                                timestampMillis = System.currentTimeMillis()
                            )
                        }
                        Result.success()
                    }
                },
                onFailure = { error ->
                    val root = error.unwrapFirestoreException()
                    if (root is FirebaseFirestoreException &&
                        (root.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                            root.code == FirebaseFirestoreException.Code.UNAUTHENTICATED)
                    ) {
                        Log.w(TAG, "Leitura semanal ignorada sem autenticação/permissão: ${root.code}")
                        Result.success()
                    } else if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                        Log.w(TAG, "Falha transitória ao verificar estoque semanal; reagendando tentativa", root)
                        Result.retry()
                    } else {
                        Log.w(TAG, "Limite de tentativas atingido na verificação semanal", root)
                        Result.success()
                    }
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Erro inesperado na verificação semanal de estoque", e)
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.success()
        }
    }
}

object WeeklyLowStockScheduler {
    const val UNIQUE_WORK_NAME = "astro_weekly_low_stock_check"
    const val REPEAT_INTERVAL_DAYS = 7L

    fun buildWeeklyWorkRequest(): PeriodicWorkRequest {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        return PeriodicWorkRequestBuilder<WeeklyLowStockWorker>(
            REPEAT_INTERVAL_DAYS,
            TimeUnit.DAYS
        )
            .setConstraints(constraints)
            .setInitialDelay(REPEAT_INTERVAL_DAYS, TimeUnit.DAYS)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                30,
                TimeUnit.MINUTES
            )
            .addTag(UNIQUE_WORK_NAME)
            .build()
    }

    fun scheduleWeekly(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            buildWeeklyWorkRequest()
        )
    }

    fun cancelWeekly(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
    }
}
