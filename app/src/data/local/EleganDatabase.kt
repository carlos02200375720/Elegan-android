package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PendingVisitorShareEntity::class,
        PendingLearningEventEntity::class,
        FailedLearningEventEntity::class
    ],
    version = EleganDatabase.SCHEMA_VERSION,
    exportSchema = true
)
internal abstract class EleganDatabase : RoomDatabase() {
    abstract fun pendingVisitorShareDao(): PendingVisitorShareDao
    abstract fun pendingLearningEventDao(): PendingLearningEventDao

    companion object {
        const val DATABASE_NAME = "elegan_local.db"
        const val SCHEMA_VERSION = 8

        /**
         * Migración explícita v1 -> v2: crea las tablas locales para el catálogo persistente
         * (`cached_products` con sus índices y `product_remote_keys` para Paging 3)
         * preservando intacta la cola de eventos `pending_visitor_shares`.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_products` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `categoryId` TEXT NOT NULL,
                        `categoryName` TEXT NOT NULL,
                        `price` REAL NOT NULL,
                        `imageUrl` TEXT NOT NULL,
                        `videoUrl` TEXT NOT NULL,
                        `hasVideo` INTEGER NOT NULL,
                        `inStock` INTEGER NOT NULL,
                        `allowCashOnDelivery` INTEGER NOT NULL,
                        `mediaFormat` TEXT NOT NULL,
                        `selectedShippingId` TEXT NOT NULL,
                        `reviewCount` INTEGER NOT NULL,
                        `likesCount` INTEGER,
                        `commentsCount` INTEGER,
                        `savesCount` INTEGER,
                        `sharesCount` INTEGER,
                        `imagesJson` TEXT NOT NULL,
                        `galleryVideoUrlsJson` TEXT NOT NULL,
                        `sizesJson` TEXT NOT NULL,
                        `colorsJson` TEXT NOT NULL,
                        `shippingMethodsJson` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `syncedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_products_categoryId` ON `cached_products` (`categoryId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_products_inStock` ON `cached_products` (`inStock`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cached_products_sortOrder` ON `cached_products` (`sortOrder`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `product_remote_keys` (
                        `queryKey` TEXT NOT NULL,
                        `nextPage` INTEGER,
                        `lastUpdatedMs` INTEGER NOT NULL,
                        `serverPaginated` INTEGER NOT NULL,
                        PRIMARY KEY(`queryKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS pending_learning_events (
                        eventId TEXT NOT NULL,
                        eventType TEXT NOT NULL,
                        productId TEXT,
                        categoryId TEXT,
                        placement TEXT,
                        source TEXT,
                        position INTEGER,
                        queryLength INTEGER,
                        sessionId TEXT NOT NULL,
                        visitorId TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        PRIMARY KEY(eventId)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_pending_learning_events_visitorId_createdAt ON pending_learning_events (visitorId, createdAt)")
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pending_learning_events ADD COLUMN userId TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_pending_learning_events_userId_createdAt ON pending_learning_events (userId, createdAt)")
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pending_learning_events ADD COLUMN modelVersion TEXT")
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pending_learning_events ADD COLUMN recommendationRequestId TEXT")
                db.execSQL("ALTER TABLE pending_learning_events ADD COLUMN impressionId TEXT")
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS failed_learning_events (
                        eventId TEXT NOT NULL,
                        eventType TEXT NOT NULL,
                        productId TEXT,
                        categoryId TEXT,
                        placement TEXT,
                        source TEXT,
                        position INTEGER,
                        queryLength INTEGER,
                        sessionId TEXT NOT NULL,
                        visitorId TEXT NOT NULL,
                        userId TEXT,
                        modelVersion TEXT,
                        recommendationRequestId TEXT,
                        impressionId TEXT,
                        createdAt INTEGER NOT NULL,
                        failureType TEXT NOT NULL,
                        httpStatus INTEGER,
                        failedAt INTEGER NOT NULL,
                        PRIMARY KEY(eventId)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_failed_learning_events_failedAt ON failed_learning_events (failedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_failed_learning_events_eventType_failedAt ON failed_learning_events (eventType, failedAt)")
            }
        }

        /**
         * Elimina las tablas heredadas del catálogo local: el backend es la única fuente
         * de productos y Room conserva únicamente colas operativas pendientes.
         */
        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS product_remote_keys")
                db.execSQL("DROP TABLE IF EXISTS cached_products")
            }
        }

        /**
         * Registro explícito de migraciones preservando las colas locales operativas.
         */
        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
            MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8
        )

        @Volatile
        private var instance: EleganDatabase? = null

        fun createBuilder(
            context: Context,
            databaseName: String = DATABASE_NAME
        ): Builder<EleganDatabase> =
            Room.databaseBuilder(
                context.applicationContext,
                EleganDatabase::class.java,
                databaseName
            ).addMigrations(*ALL_MIGRATIONS)

        fun getInstance(context: Context): EleganDatabase {
            return instance ?: synchronized(this) {
                instance ?: createBuilder(context)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
