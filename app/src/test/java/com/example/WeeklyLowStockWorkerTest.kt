package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.CategoryEntity
import com.example.data.local.ProductEntity
import com.example.data.repository.ThemePreferencesRepository
import com.example.notifications.LowStockReminderPolicy
import com.example.notifications.WeeklyLowStockScheduler
import com.example.notifications.WeeklyLowStockWorker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WeeklyLowStockWorkerTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.DEBUG)
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    @Test
    fun `scheduleWeekly enqueues unique 7-day periodic work with connected network constraint and cancels cleanly`() {
        WeeklyLowStockScheduler.scheduleWeekly(context)

        val workManager = WorkManager.getInstance(context)
        val infos = workManager.getWorkInfosForUniqueWork(WeeklyLowStockScheduler.UNIQUE_WORK_NAME).get()
        assertEquals(1, infos.size)
        val info = infos.first()
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        assertEquals(TimeUnit.DAYS.toMillis(7), info.periodicityInfo?.repeatIntervalMillis)

        val originalId = info.id
        // Re-scheduling with KEEP preserves existing schedule
        WeeklyLowStockScheduler.scheduleWeekly(context)
        val infosAfterKeep = workManager.getWorkInfosForUniqueWork(WeeklyLowStockScheduler.UNIQUE_WORK_NAME).get()
        assertEquals(originalId, infosAfterKeep.first().id)

        WeeklyLowStockScheduler.cancelWeekly(context)
        val infosAfterCancel = workManager.getWorkInfosForUniqueWork(WeeklyLowStockScheduler.UNIQUE_WORK_NAME).get()
        assertEquals(WorkInfo.State.CANCELLED, infosAfterCancel.first().state)
    }

    @Test
    fun `filterLowStockForRestock excludes singleConsumption categories and sorts by lowest stock`() {
        val categories = listOf(
            CategoryEntity(id = 1L, name = "Despensa", colorHex = 0xFF5B3DF5, singleConsumption = false),
            CategoryEntity(id = 2L, name = "Consumo Único", colorHex = 0xFFDB2777, singleConsumption = true)
        )
        val products = listOf(
            ProductEntity(id = 10L, name = "Coxinha", categoryId = 2L, quantity = 0.0, minStock = 1.0),
            ProductEntity(id = 11L, name = "Arroz", categoryId = 1L, quantity = 1.0, minStock = 2.0),
            ProductEntity(id = 12L, name = "Café", categoryId = 1L, quantity = 0.0, minStock = 1.0),
            ProductEntity(id = 13L, name = "Macarrão", categoryId = 1L, quantity = 5.0, minStock = 2.0),
            ProductEntity(id = 14L, name = "Sem categoria", categoryId = null, quantity = 0.0, minStock = 1.0)
        )

        val filtered = LowStockReminderPolicy.filterLowStockForRestock(products, categories)
        assertEquals(listOf(12L, 14L, 11L), filtered.map { it.id })
        assertTrue(filtered.none { it.id == 10L })
        assertTrue(filtered.none { it.id == 13L })
    }

    @Test
    fun `worker returns success cleanly when notifications are disabled or user is not signed in`() = runTest {
        val prefs = ThemePreferencesRepository(context)
        prefs.setLowStockNotificationsEnabled(false)

        val workerDisabled = TestListenableWorkerBuilder<WeeklyLowStockWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), workerDisabled.doWork())

        prefs.setLowStockNotificationsEnabled(true)
        val workerNoSession = TestListenableWorkerBuilder<WeeklyLowStockWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), workerNoSession.doWork())
    }
}
