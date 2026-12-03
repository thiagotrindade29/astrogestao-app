package com.example

import com.example.data.remote.FileReplacementJournalStore
import com.example.data.remote.PendingReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataReplacementJournalTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val sample = PendingReplacement(
        householdId = "casa123",
        phase = PendingReplacement.Phase.WRITING,
        oldPaths = listOf(
            "households/casa123/products/1",
            "households/casa123/stockMovements/2"
        ),
        previousNextProductSeq = 42L
    )

    @Test
    fun `diario sobrevive a ida e volta em JSON`() {
        assertEquals(sample, PendingReplacement.fromJson(sample.toJson()))
    }

    @Test
    fun `arquivo guarda, troca de fase e limpa`() {
        val file = File(tmp.root, "journal.json")
        val store = FileReplacementJournalStore(file)
        assertFalse(store.hasPending())
        assertNull(store.load())

        store.save(sample)
        assertTrue(store.hasPending())
        assertEquals(sample, store.load())

        val deleting = sample.copy(phase = PendingReplacement.Phase.DELETING)
        store.save(deleting)
        assertEquals(deleting, store.load())

        store.clear()
        assertFalse(store.hasPending())
        assertNull(store.load())
    }

    @Test
    fun `arquivo corrompido e descartado`() {
        val file = File(tmp.root, "journal.json")
        file.writeText("{\"householdId\": \"casa", Charsets.UTF_8)
        val store = FileReplacementJournalStore(file)
        assertNull(store.load())
        assertFalse(store.hasPending())
    }
}
