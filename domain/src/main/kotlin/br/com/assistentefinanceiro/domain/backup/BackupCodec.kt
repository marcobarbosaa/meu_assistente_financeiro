package br.com.assistentefinanceiro.domain.backup

import br.com.assistentefinanceiro.domain.ledger.TransactionError
import br.com.assistentefinanceiro.domain.ledger.validate
import br.com.assistentefinanceiro.domain.model.HistoryEntry
import br.com.assistentefinanceiro.domain.model.Ledger
import br.com.assistentefinanceiro.domain.money.Money
import br.com.assistentefinanceiro.domain.planning.validate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupData(val ledger: Ledger, val history: List<HistoryEntry>)

enum class BackupProblem(val message: String) {
    NOT_A_BACKUP("O arquivo não é um backup deste aplicativo."),
    NEWER_VERSION("O backup foi criado por uma versão mais nova do aplicativo."),
    PASSWORD_OR_DAMAGED("Senha incorreta ou arquivo danificado."),
    INVALID_CONTENT("O conteúdo do backup está inconsistente."),
}

class BackupException(val problem: BackupProblem, cause: Throwable? = null) :
    RuntimeException(problem.message, cause)

/**
 * Arquivo: "AFBK", versão, iterações, sal, vetor e o JSON cifrado com AES-256-GCM.
 * O cabeçalho é autenticado junto, então não pode ser trocado sem ser percebido.
 */
class BackupCodec(private val iterations: Int = 600_000) {
    fun encrypt(data: BackupData, password: CharArray): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC).put(VERSION).putInt(iterations).put(salt).put(iv).array()
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, iv, iterations, header)
        val plain = Json.encodeToString(BackupData.serializer(), data).encodeToByteArray()
        return header + cipher.doFinal(plain)
    }

    fun decrypt(file: ByteArray, password: CharArray): BackupData {
        if (file.size < HEADER_BYTES || !file.copyOf(MAGIC.size).contentEquals(MAGIC)) {
            throw BackupException(BackupProblem.NOT_A_BACKUP)
        }
        val header = file.copyOf(HEADER_BYTES)
        val buffer = ByteBuffer.wrap(header, MAGIC.size, HEADER_BYTES - MAGIC.size)
        if (buffer.get() > VERSION) throw BackupException(BackupProblem.NEWER_VERSION)
        val rounds = buffer.int
        // O número vem do arquivo: sem limite, um arquivo forjado travaria o aparelho.
        if (rounds !in 1..MAX_ITERATIONS) throw BackupException(BackupProblem.PASSWORD_OR_DAMAGED)
        val salt = ByteArray(SALT_BYTES).also { buffer.get(it) }
        val iv = ByteArray(IV_BYTES).also { buffer.get(it) }

        val plain = try {
            cipher(Cipher.DECRYPT_MODE, password, salt, iv, rounds, header)
                .doFinal(file, HEADER_BYTES, file.size - HEADER_BYTES)
        } catch (error: GeneralSecurityException) {
            throw BackupException(BackupProblem.PASSWORD_OR_DAMAGED, error)
        }
        val data = try {
            Json.decodeFromString(BackupData.serializer(), plain.decodeToString())
        } catch (error: RuntimeException) {
            throw BackupException(BackupProblem.INVALID_CONTENT, error)
        }
        if (!data.isConsistent()) throw BackupException(BackupProblem.INVALID_CONTENT)
        return data
    }

    private fun cipher(
        mode: Int,
        password: CharArray,
        salt: ByteArray,
        iv: ByteArray,
        rounds: Int,
        header: ByteArray,
    ): Cipher {
        val spec = PBEKeySpec(password, salt, rounds, KEY_BITS)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            updateAAD(header)
        }
    }

    /** Recusa antes de apagar qualquer coisa o que o banco não aceitaria ou o app não mostraria. */
    private fun BackupData.isConsistent(): Boolean {
        fun unique(ids: List<Long>) = ids.all { it > 0 } && ids.size == ids.toSet().size
        val categories = ledger.categories.map { it.id }.toSet()
        val transactions = ledger.transactions.map { it.id }.toSet()
        if (ledger.cards.any { it.closingDay !in 1..31 || it.dueDay !in 1..31 }) return false
        val commitments = ledger.commitments.map { it.id }.toSet()
        val settled = ledger.settlements.map { it.commitmentId to it.month }
        val payments = ledger.settlements.mapNotNull { it.transactionId }
        val accounts = ledger.accounts.map { it.id }.toSet()
        val cards = ledger.cards.map { it.id }.toSet()
        val batches = ledger.imports.map { it.id }.toSet()
        val lines = ledger.importItems.map { it.batchId to it.key }
        val importsOk = unique(ledger.imports.map { it.id }) &&
            ledger.imports.all {
                (it.accountId == null || it.accountId in accounts) && (it.cardId == null || it.cardId in cards) &&
                    it.openingAdjustment.withinLimit
            } &&
            lines.size == lines.toSet().size &&
            ledger.importItems.all { it.batchId in batches && it.transactionId in transactions }
        if (!importsOk) return false
        val slips = ledger.slips
        val billsOk = slips.map { it.commitmentId to it.month }.toSet().size == slips.size &&
            slips.map { it.barcode }.toSet().size == slips.size &&
            slips.all {
                it.commitmentId in commitments && it.barcode.length == 44 && it.barcode.all(Char::isDigit) &&
                    it.amount > Money(0) && it.amount.withinLimit
            } &&
            ledger.subscriptions.map { it.key }.toSet().size == ledger.subscriptions.size &&
            ledger.subscriptions.all { it.key.isNotBlank() }
        if (!billsOk) return false
        val goals = ledger.goals.map { it.id }.toSet()
        val receivables = ledger.receivables.map { it.id }.toSet()
        val received = ledger.receivablePayments.mapNotNull { it.transactionId }
        val planningOk = unique(ledger.budgets.map { it.id }) &&
            ledger.budgets.map { it.categoryId to it.month }.toSet().size == ledger.budgets.size &&
            ledger.budgets.all { (it.categoryId == null || it.categoryId in categories) && it.validate().isEmpty() } &&
            unique(ledger.goals.map { it.id }) &&
            ledger.goals.all { (it.accountId == null || it.accountId in accounts) && it.validate().isEmpty() } &&
            unique(ledger.goalEntries.map { it.id }) &&
            ledger.goalEntries.all { it.goalId in goals && it.amount != Money(0) && it.amount.withinLimit } &&
            unique(ledger.receivables.map { it.id }) &&
            ledger.receivables.all {
                (it.transactionId == null || it.transactionId in transactions) && it.validate().isEmpty()
            } &&
            unique(ledger.receivablePayments.map { it.id }) &&
            ledger.receivablePayments.all {
                it.receivableId in receivables && it.amount > Money(0) && it.amount.withinLimit &&
                    (it.transactionId == null || it.transactionId in transactions)
            } &&
            (payments + received).size == (payments + received).toSet().size
        if (!planningOk) return false
        return unique(ledger.commitments.map { it.id }) &&
            ledger.commitments.all { it.validate().isEmpty() } &&
            settled.size == settled.toSet().size &&
            payments.size == payments.toSet().size &&
            ledger.settlements.all {
                it.commitmentId in commitments && (it.transactionId == null || it.transactionId in transactions)
            } &&
            unique(ledger.captures.map { it.id }) &&
            ledger.captures.all {
                it.amount.withinLimit && (it.transactionId == null || it.transactionId in transactions)
            } &&
            ledger.accounts.all { it.openingBalance.withinLimit } &&
            ledger.cards.all { it.limit?.withinLimit != false } &&
            unique(ledger.accounts.map { it.id }) &&
            unique(ledger.cards.map { it.id }) &&
            unique(ledger.categories.map { it.id }) &&
            unique(ledger.transactions.map { it.id }) &&
            ledger.transactions.all { item ->
                val errors: List<TransactionError> = ledger.validate(item)
                errors.isEmpty() &&
                    (item.categoryId == null || item.categoryId in categories) &&
                    item.splits.all { it.categoryId == null || it.categoryId in categories }
            } &&
            history.all { it.transactionId in transactions }
    }

    private companion object {
        val MAGIC = "AFBK".encodeToByteArray()
        // 2: capturas. 3: contas a pagar e parcelas. 4: importações. 5: boletos e recorrências.
        // 6: orçamentos, metas e valores a receber. Os anteriores continuam sendo lidos.
        const val VERSION: Byte = 6
        const val SALT_BYTES = 16
        const val IV_BYTES = 12
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val MAX_ITERATIONS = 5_000_000
        const val HEADER_BYTES = 4 + 1 + 4 + SALT_BYTES + IV_BYTES
    }
}
