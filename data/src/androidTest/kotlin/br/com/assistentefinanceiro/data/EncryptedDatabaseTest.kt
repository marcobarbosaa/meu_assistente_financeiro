package br.com.assistentefinanceiro.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.File
import java.security.KeyStore
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors

@RunWith(AndroidJUnit4::class)
class EncryptedDatabaseTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "test.db"
    private val dbFile: File get() = context.getDatabasePath(name)
    private val keyFile: File get() = File(context.noBackupFilesDir, "$name.key")

    @Before
    @After
    fun clean() {
        context.deleteDatabase(name)
        keyFile.delete()
    }

    private fun writeOneAccount() = runBlocking {
        val db = openDatabase(context, name)
        db.finance().upsert(AccountEntity(institution = "inter", name = "Conta", openingBalanceCents = 12_345))
        db.close()
    }

    private fun readAccounts() = runBlocking {
        val db = openDatabase(context, name)
        try {
            db.finance().accounts()
        } finally {
            db.close()
        }
    }

    @Test
    fun dataSurvivesReopening() {
        writeOneAccount()

        assertEquals(listOf(12_345L), readAccounts().map { it.openingBalanceCents })
    }

    @Test
    fun fileIsNotPlainSqlite() {
        writeOneAccount()

        // readNBytes só existe a partir da API 33; o minSdk é 29.
        val header = ByteArray(15)
        DataInputStream(dbFile.inputStream()).use { it.readFully(header) }
        assertFalse(String(header, Charsets.US_ASCII) == "SQLite format 3")
    }

    @Test
    fun damagedKeyFailsAndKeepsTheDatabase() {
        writeOneAccount()
        val before = dbFile.readBytes()
        keyFile.writeBytes(ByteArray(40) { 7 })

        assertThrows(DatabaseKeyException::class.java) { openDatabase(context, name) }
        assertArrayEquals(before, dbFile.readBytes())
    }

    @Test
    fun missingKeyWithExistingDatabaseFailsAndKeepsTheDatabase() {
        writeOneAccount()
        val before = dbFile.readBytes()
        keyFile.delete()

        assertThrows(DatabaseKeyException::class.java) { openDatabase(context, name) }
        assertArrayEquals(before, dbFile.readBytes())
    }

    @Test
    fun simultaneousFirstUseYieldsOneKey() {
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        try {
            repeat(10) {
                keyFile.delete()
                val start = CyclicBarrier(threads)
                val open = Callable {
                    start.await()
                    DatabaseKeyStore(context, name).getOrCreate(databaseExists = false).toList()
                }
                val keys = pool.invokeAll(List(threads) { open }).map { it.get() }

                assertEquals(1, keys.distinct().size)
                assertEquals(keys.first(), DatabaseKeyStore(context, name).getOrCreate(databaseExists = true).toList())
            }
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun unreadableKeyWithoutDatabaseIsReplaced() {
        keyFile.writeBytes(ByteArray(5) { 1 })

        writeOneAccount()

        assertEquals(1, readAccounts().size)
    }

    @Test
    fun lostKeystoreKeyFailsWithoutCreatingAnother() {
        writeOneAccount()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.deleteEntry("database_key_wrapper")

        assertThrows(DatabaseKeyException::class.java) { openDatabase(context, name) }
        assertFalse(keyStore.containsAlias("database_key_wrapper"))
    }

    @Test
    fun damagedPageDoesNotDeleteTheDatabase() {
        runBlocking {
            val db = openDatabase(context, name)
            repeat(400) {
                db.finance().upsert(AccountEntity(institution = "inter", name = "x".repeat(200), openingBalanceCents = 1))
            }
            db.close()
        }
        // Estraga o último terço: o cabeçalho continua válido e o erro só aparece na leitura.
        val damaged = dbFile.readBytes()
        for (index in damaged.size * 2 / 3 until damaged.size) damaged[index] = (index % 251).toByte()
        dbFile.writeBytes(damaged)

        assertThrows(Exception::class.java) { readAccounts() }
        assertArrayEquals(damaged, dbFile.readBytes())
    }
}
