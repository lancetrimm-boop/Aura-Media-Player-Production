package com.example.data.worker

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AuraEnrichmentWorker
import com.example.data.MediaRepository
import com.example.data.db.AuraDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AuraEnrichmentWorkManagerTest {

    private lateinit var context: Context
    private val testDispatcher = StandardTestDispatcher()
    private var database: AuraDatabase? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @After
    fun tearDown() {
        try { database?.close() } catch (_: Exception) {}
        Dispatchers.resetMain()
    }

    @Test
    fun testWorkManagerActualEnqueue() {
        val workManager = WorkManager.getInstance(context)

        AuraEnrichmentWorker.schedule(context)

        val workInfos = workManager.getWorkInfosByTag("AuraEnrichmentWorker").get()
        assertNotNull(workInfos)
        assertTrue("WorkManager must contain enqueued AuraEnrichmentWorker request", workInfos.isNotEmpty())
    }

    @Test
    fun testWorkRequestConfiguration() {
        val workManager = WorkManager.getInstance(context)

        AuraEnrichmentWorker.schedule(context)

        val workInfos = workManager.getWorkInfosByTag("AuraEnrichmentWorker").get()
        val workInfo = workInfos.first()

        // 1. Verify tag
        assertTrue("Request tag must be AuraEnrichmentWorker", workInfo.tags.contains("AuraEnrichmentWorker"))

        // 2. Verify WorkInfo state is ENQUEUED or RUNNING
        assertTrue(
            "State must be ENQUEUED or RUNNING",
            workInfo.state == WorkInfo.State.ENQUEUED || workInfo.state == WorkInfo.State.RUNNING
        )
    }

    @Test
    fun testUniqueWorkReplacementSemantics() {
        val workManager = WorkManager.getInstance(context)

        // Enqueue first time
        AuraEnrichmentWorker.schedule(context)
        val initialWorkId = workManager.getWorkInfosByTag("AuraEnrichmentWorker").get().first().id

        // Enqueue second time (testing ExistingWorkPolicy.REPLACE)
        AuraEnrichmentWorker.schedule(context)

        val workInfos = workManager.getWorkInfosByTag("AuraEnrichmentWorker").get()
        val activeWork = workInfos.filter { it.state != WorkInfo.State.CANCELLED }

        // ExistingWorkPolicy.REPLACE guarantees exactly 1 active work request
        assertEquals("ExistingWorkPolicy.REPLACE must maintain exactly 1 active work request", 1, activeWork.size)
        // The newly scheduled work replaces the old work
        assertNotEquals("New work request ID must differ from replaced work ID", initialWorkId, activeWork.first().id)
    }

    @Test
    fun testRetryFailedEnrichmentEnqueuesWorker() = runTest(testDispatcher.scheduler) {
        val repository = MediaRepository.getInstance(context)
        repository.setApplicationContextForTesting(context)
        
        database = Room.inMemoryDatabaseBuilder(context, AuraDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository.setDatabaseForTesting(database!!)

        repository.retryFailedEnrichment()
        Thread.sleep(300)
        advanceUntilIdle()

        val workManager = WorkManager.getInstance(context)
        val workInfos = workManager.getWorkInfosByTag("AuraEnrichmentWorker").get()
        assertNotNull(workInfos)
        assertTrue("retryFailedEnrichment must enqueue AuraEnrichmentWorker via WorkManager", workInfos.isNotEmpty())
    }

    @Test
    fun testTestDriverWorkerExecution() {
        val testDriver = WorkManagerTestInitHelper.getTestDriver(context)
        val workManager = WorkManager.getInstance(context)

        AuraEnrichmentWorker.schedule(context)
        val workInfoBefore = workManager.getWorkInfosByTag("AuraEnrichmentWorker").get().first()

        // Drive constraints satisfied
        testDriver?.setAllConstraintsMet(workInfoBefore.id)

        val workInfoAfter = workManager.getWorkInfosByTag("AuraEnrichmentWorker").get().first()
        assertNotNull(workInfoAfter)
    }
}
