package br.com.assistentefinanceiro.data

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AccountEntity::class,
        CardEntity::class,
        CategoryEntity::class,
        EntryEntity::class,
        SplitEntity::class,
        HistoryEntity::class,
        CaptureEntity::class,
        CommitmentEntity::class,
        SettlementEntity::class,
        ImportBatchEntity::class,
        ImportItemEntity::class,
        SlipEntity::class,
        SubscriptionEntity::class,
    ],
    version = 5,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
    ],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun finance(): FinanceDao
}

private val InitialCategories = listOf(
    "Alimentação", "Transporte", "Combustível", "Lazer", "Entretenimento", "Saúde", "Educação",
    "Moradia", "Supermercado", "Tecnologia", "Compras", "Assinaturas", "Investimentos", "Outros",
)

/** Só na criação do banco: categorias apagadas pelo usuário não voltam. */
internal object SeedCategories : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        InitialCategories.forEach { db.execSQL("INSERT INTO category (name) VALUES (?)", arrayOf(it)) }
    }
}
