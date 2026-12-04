package com.example

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadState
import androidx.paging.LoadType
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.example.data.local.EleganDatabase
import com.example.data.local.ProductEntity
import com.example.data.local.toEntity
import com.example.data.model.Product
import com.example.data.model.ProductShippingMethod
import com.example.data.repository.ProductosRemoteMediator
import com.example.data.repository.RepositorioCatalogo
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PruebasRoomCatalogoOfflineTest {

    private fun sampleProductMap(
        id: String,
        name: String,
        categoryId: String = "trajes",
        categoryName: String = "Trajes",
        price: Double = 5200.0,
        inStock: Boolean = true
    ): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "description" to "Confección artesanal italiana para $name",
        "categoryId" to categoryId,
        "categoryName" to categoryName,
        "price" to price.toLong(),
        "imageUrl" to "https://cdn.example.com/$id.jpg",
        "images" to listOf("https://cdn.example.com/$id.jpg", "https://cdn.example.com/$id-2.jpg"),
        "videoUrl" to "https://cdn.example.com/$id.mp4",
        "galleryVideoUrls" to listOf("https://cdn.example.com/$id-detail.mp4"),
        "hasVideo" to true,
        "inStock" to inStock,
        "allowCashOnDelivery" to true,
        "mediaFormat" to "4:5",
        "sizes" to listOf("M", "L"),
        "colors" to listOf("Azul Marino", "Borgoña"),
        "shippingMethods" to listOf(
            mapOf(
                "id" to "ship_express",
                "name" to "Envío Express",
                "price" to 250,
                "deliveryTime" to "24-48h",
                "origin" to "Santo Domingo"
            )
        ),
        "selectedShippingId" to "ship_express",
        "reviewCount" to 12,
        "likesCount" to 44,
        "commentsCount" to 7,
        "savesCount" to 19,
        "sharesCount" to 5
    )

    @Test
    fun `migracion conserva pending_visitor_shares y mantiene compatibilidad del esquema local legado`(): Unit = runBlocking {
        val context = obtenerContextoPrueba()
        val dbName = "elegan_real_migration_1_2_${UUID.randomUUID()}.db"

        // 1. Crear manualmente una base SQLite con el esquema exacto de versión 1
        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `pending_visitor_shares` (
                                `eventId` TEXT NOT NULL,
                                `productId` TEXT NOT NULL,
                                `visitorId` TEXT NOT NULL,
                                `createdAt` INTEGER NOT NULL,
                                PRIMARY KEY(`eventId`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            INSERT INTO `pending_visitor_shares` (`eventId`, `productId`, `visitorId`, `createdAt`)
                            VALUES ('evt_v1_preserved', 'prod_legacy_1', 'visitor_v1', 1700000123456)
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        v1Helper.writableDatabase.close()
        v1Helper.close()

        // 2. Abrir la misma base con EleganDatabase (v2 + MIGRATION_1_2)
        val migratedDb = EleganDatabase.createBuilder(context, dbName).build()
        try {
            val preservedShares = migratedDb.pendingVisitorShareDao().getPendingShares()
            assertEquals(1, preservedShares.size)
            assertEquals("evt_v1_preserved", preservedShares[0].eventId)
            assertEquals("prod_legacy_1", preservedShares[0].productId)
            assertEquals("visitor_v1", preservedShares[0].visitorId)
            assertEquals(1_700_000_123_456L, preservedShares[0].createdAt)

            // 3. Verificar que las nuevas tablas de catálogo funcionan sobre la base migrada
            val product = Product(
                id = "prod_migrated_ok",
                name = "Saco Sartorial",
                categoryId = "trajes",
                categoryName = "Trajes",
                price = 7900.0,
                inStock = true,
                shippingMethods = listOf(
                    ProductShippingMethod("s1", "Estándar", 150.0, "2 días", "Atelier")
                )
            )
            migratedDb.productDao().upsert(product.toEntity(sortOrder = 0))
            val loaded = migratedDb.productDao().getById("prod_migrated_ok")
            assertNotNull(loaded)
            assertEquals("Saco Sartorial", loaded?.name)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

}
