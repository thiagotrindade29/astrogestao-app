package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CategoryEntity::class,
        ProductEntity::class,
        ProductAliasEntity::class,
        StockMovementEntity::class,
        MarketCheckoutEntity::class,
        HouseholdUserEntity::class
    ],
    version = 5,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun productDao(): ProductDao
    abstract fun productAliasDao(): ProductAliasDao
    abstract fun stockMovementDao(): StockMovementDao
    abstract fun marketCheckoutDao(): MarketCheckoutDao
    abstract fun householdUserDao(): HouseholdUserDao

    companion object {
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE categories ADD COLUMN singleConsumption INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE market_checkouts ADD COLUMN nfceAccessKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE market_checkouts ADD COLUMN nfceUrl TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE market_checkouts ADD COLUMN itemsSummaryJson TEXT NOT NULL DEFAULT ''")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "astrogestao_erp.db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                    // Não há migração de 1 ou 2 para 3. Este arquivo já nasceu na versão 3
                    // (a versão 1 era de outro app, em astrogestao.db), mas um banco nessas
                    // versões derrubaria o app; recriar vazio é seguro porque o Room só guarda
                    // dados antigos à espera de migração para a nuvem.
                    .fallbackToDestructiveMigrationFrom(true, 1, 2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
