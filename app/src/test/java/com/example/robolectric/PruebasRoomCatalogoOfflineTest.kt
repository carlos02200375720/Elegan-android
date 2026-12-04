package com.example.robolectric

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.EleganDatabase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PruebasCatalogoBackendOnlyTest {
    @Test
    fun `Room no conserva tablas locales de productos y preserva las colas operativas`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EleganDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sqlite = db.openHelper.writableDatabase
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS cached_products (id TEXT PRIMARY KEY NOT NULL)")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS product_remote_keys (queryKey TEXT PRIMARY KEY NOT NULL)")
            EleganDatabase.MIGRATION_7_8.migrate(sqlite)

            val cursor = sqlite.query("SELECT name FROM sqlite_master WHERE type='table'")
            val tables = buildSet {
                cursor.use {
                    val index = it.getColumnIndex("name")
                    while (it.moveToNext()) add(it.getString(index))
                }
            }
            assertFalse("La tabla de productos heredada debe eliminarse", "cached_products" in tables)
            assertFalse("Las claves de paginación heredadas deben eliminarse", "product_remote_keys" in tables)
            assertTrue("La cola de eventos de aprendizaje debe conservarse", "pending_learning_events" in tables)
        } finally {
            db.close()
        }
    }
}
