package br.com.assistentefinanceiro.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val NAME = "migration-test.db"

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    init {
        System.loadLibrary("sqlcipher")
    }

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation,
        AppDatabase::class.java,
        emptyList(),
        SupportOpenHelperFactory("chave de teste".toByteArray(), null, false),
    )

    @Test
    fun phaseOneDataSurvivesTheUpgrade() {
        instrumentation.targetContext.deleteDatabase(NAME)
        helper.createDatabase(NAME, 1).apply {
            execSQL("INSERT INTO account (id, institution, name, openingBalanceCents) VALUES (1, 'inter', 'Conta', 500)")
            execSQL(
                "INSERT INTO entry (id, type, amountCents, date, description, accountId, notes, origin) " +
                    "VALUES (1, 'EXPENSE', 100, '2026-12-15', 'Mercado', 1, '', 'MANUAL')",
            )
            close()
        }

        val upgraded = helper.runMigrationsAndValidate(NAME, 2, true)

        upgraded.query("SELECT (SELECT COUNT(*) FROM entry), (SELECT COUNT(*) FROM source_record)").use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
            assertEquals(0, it.getInt(1))
        }
        upgraded.close()
    }

    @Test
    fun phaseTwoDataSurvivesTheUpgrade() {
        instrumentation.targetContext.deleteDatabase(NAME)
        helper.createDatabase(NAME, 2).apply {
            execSQL("INSERT INTO account (id, institution, name, openingBalanceCents) VALUES (1, 'inter', 'Conta', 500)")
            execSQL(
                "INSERT INTO entry (id, type, amountCents, date, description, accountId, notes, origin) " +
                    "VALUES (1, 'EXPENSE', 100, '2026-12-15', 'Mercado', 1, '', 'MANUAL')",
            )
            close()
        }

        val upgraded = helper.runMigrationsAndValidate(NAME, 3, true)

        upgraded.query(
            "SELECT inFreeBalance, installments, paidInstallments, (SELECT COUNT(*) FROM commitment) " +
                "FROM account, entry",
        ).use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
            assertEquals(1, it.getInt(1))
            assertEquals(0, it.getInt(2))
            assertEquals(0, it.getInt(3))
        }
        upgraded.close()
    }

    @Test
    fun phaseThreeDataSurvivesTheUpgrade() {
        instrumentation.targetContext.deleteDatabase(NAME)
        helper.createDatabase(NAME, 3).apply {
            execSQL("INSERT INTO account (id, institution, name, openingBalanceCents) VALUES (1, 'inter', 'Conta', 500)")
            execSQL(
                "INSERT INTO entry (id, type, amountCents, date, description, accountId, notes, origin) " +
                    "VALUES (1, 'EXPENSE', 100, '2026-12-15', 'Mercado', 1, '', 'MANUAL')",
            )
            close()
        }

        val upgraded = helper.runMigrationsAndValidate(NAME, 4, true)

        upgraded.query("SELECT (SELECT COUNT(*) FROM entry), (SELECT COUNT(*) FROM import_batch)").use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
            assertEquals(0, it.getInt(1))
        }
        upgraded.close()
    }

    @Test
    fun phaseFourDataSurvivesTheUpgrade() {
        instrumentation.targetContext.deleteDatabase(NAME)
        helper.createDatabase(NAME, 4).apply {
            execSQL(
                "INSERT INTO commitment (id, kind, description, amountCents, firstDue, monthly, estimated) " +
                    "VALUES (1, 'PAYABLE', 'Luz', 100, '2026-12-20', 1, 0)",
            )
            close()
        }

        val upgraded = helper.runMigrationsAndValidate(NAME, 5, true)

        upgraded.query(
            "SELECT (SELECT COUNT(*) FROM commitment), (SELECT COUNT(*) FROM bill_slip), " +
                "(SELECT COUNT(*) FROM subscription)",
        ).use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
            assertEquals(0, it.getInt(1))
            assertEquals(0, it.getInt(2))
        }
        upgraded.close()
    }

    @Test
    fun phaseFiveDataSurvivesTheUpgrade() {
        instrumentation.targetContext.deleteDatabase(NAME)
        helper.createDatabase(NAME, 5).apply {
            execSQL(
                "INSERT INTO commitment (id, kind, description, amountCents, firstDue, monthly, estimated) " +
                    "VALUES (1, 'PAYABLE', 'Luz', 100, '2026-12-20', 1, 0)",
            )
            close()
        }

        val upgraded = helper.runMigrationsAndValidate(NAME, 6, true)

        upgraded.query(
            "SELECT (SELECT COUNT(*) FROM commitment), (SELECT COUNT(*) FROM budget), " +
                "(SELECT COUNT(*) FROM goal), (SELECT COUNT(*) FROM receivable)",
        ).use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
            assertEquals(0, it.getInt(1) + it.getInt(2) + it.getInt(3))
        }
        upgraded.close()
    }
}
