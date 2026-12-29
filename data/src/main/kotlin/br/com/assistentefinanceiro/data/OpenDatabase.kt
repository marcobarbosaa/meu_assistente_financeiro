package br.com.assistentefinanceiro.data

import android.content.Context
import androidx.room.Room
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * Abre o banco cifrado. Sem a chave certa falha com [DatabaseKeyException] em vez de recriar um
 * banco vazio. O SQLCipher não apaga arquivo cifrado corrompido; os testes travam esse
 * comportamento, porque o Room sobre o SQLite comum apagaria.
 */
fun openDatabase(context: Context, name: String = "assistant.db"): AppDatabase {
    System.loadLibrary("sqlcipher")
    val exists = context.getDatabasePath(name).exists()
    val passphrase = DatabaseKeyStore(context, name).getOrCreate(exists)
    return Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name)
        .openHelperFactory(SupportOpenHelperFactory(passphrase))
        .addCallback(SeedCategories)
        .build()
}
