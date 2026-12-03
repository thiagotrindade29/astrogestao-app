package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LegacyRoomDatabaseTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        resetInstance()
        context.deleteDatabase("astrogestao_erp.db")
    }

    @Test
    fun `banco na versao 2 e recriado em vez de derrubar o app`() = runBlocking {
        val file = context.getDatabasePath("astrogestao_erp.db")
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE products (id INTEGER PRIMARY KEY, name TEXT)")
            db.execSQL("INSERT INTO products (id, name) VALUES (1, 'antigo')")
            db.version = 2
        }

        resetInstance()
        val room = AppDatabase.getInstance(context)
        assertTrue(room.productDao().getAllOnce().isEmpty())
        assertEquals(5, room.openHelper.readableDatabase.version)
        room.close()
    }

    private fun resetInstance() {
        val field = AppDatabase::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        (field.get(null) as AppDatabase?)?.close()
        field.set(null, null)
    }
}
