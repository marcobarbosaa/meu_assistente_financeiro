package br.com.assistentefinanceiro

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import br.com.assistentefinanceiro.data.FinanceRepository
import br.com.assistentefinanceiro.domain.importing.ImportPlan
import br.com.assistentefinanceiro.domain.importing.MAX_STATEMENT_BYTES
import br.com.assistentefinanceiro.domain.importing.StatementException
import br.com.assistentefinanceiro.domain.importing.StatementFile
import br.com.assistentefinanceiro.domain.importing.openStatement
import br.com.assistentefinanceiro.domain.model.ImportBatch
import br.com.assistentefinanceiro.domain.model.Ledger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

sealed interface DataState {
    data object Loading : DataState

    data class Ready(val ledger: Ledger) : DataState

    data class Failed(val message: String) : DataState
}

class PickedStatement(val id: Long, val name: String, val file: StatementFile)

private const val MAX_BACKUP_BYTES = 50 * 1024 * 1024

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = CompletableDeferred<FinanceRepository>()
    private val mutableState = MutableStateFlow<DataState>(DataState.Loading)
    val state: StateFlow<DataState> = mutableState.asStateFlow()

    /** Aviso curto para o usuário; a tela mostra e limpa. */
    var message by mutableStateOf<String?>(null)

    /** Sobrevive a girar o aparelho, mas não ao processo ser encerrado: aí bloqueia de novo. */
    var unlocked by mutableStateOf(false)

    /** Arquivo de backup já cifrado, à espera do destino escolhido. */
    var pendingExport: ByteArray? = null

    init {
        viewModelScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) { getApplication<AssistantApplication>().repository }
                repository.complete(opened)
                opened.ledger.collect { mutableState.value = DataState.Ready(it) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.value = DataState.Failed(
                    "Não foi possível abrir os dados. Nada foi apagado. ${error.message.orEmpty()}",
                )
            }
        }
    }

    /** Executa uma operação no repositório; uma falha vira aviso em vez de derrubar o app. */
    fun run(onDone: () -> Unit = {}, onError: () -> Unit = {}, block: suspend FinanceRepository.() -> Unit) {
        viewModelScope.launch {
            try {
                repository.await().block()
                onDone()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = error.message ?: "Não foi possível concluir."
                onError()
            }
        }
    }

    /** Uma gravação de formulário está em andamento. */
    var busy by mutableStateOf(false)
        private set

    /** O formulário que gravou deve fechar. Fica aqui porque a tela pode ter sido recriada no meio. */
    var closeForm by mutableStateOf(false)

    /** Grava a partir de um formulário: ignora um segundo toque e pede o fechamento ao terminar. */
    fun submit(block: suspend FinanceRepository.() -> Unit) {
        if (busy) return
        busy = true
        run(
            onDone = {
                busy = false
                closeForm = true
            },
            onError = { busy = false },
            block = block,
        )
    }

    /** Backup lido do arquivo, à espera da senha. */
    var restoreContent by mutableStateOf<ByteArray?>(null)

    /** Nome do arquivo a criar, quando a cifragem terminar. */
    var exportName by mutableStateOf<String?>(null)

    /** Arquivo aberto, à espera da conferência. Não sobrevive ao processo ser encerrado. */
    var statement by mutableStateOf<PickedStatement?>(null)

    fun readStatement(uri: Uri) {
        viewModelScope.launch {
            try {
                val picked = withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                    val input = resolver.openInputStream(uri) ?: throw IOException()
                    val bytes = input.use { it.readNBytesCompat(MAX_STATEMENT_BYTES + 1) }
                    PickedStatement(System.nanoTime(), name ?: uri.lastPathSegment ?: "extrato", openStatement(bytes))
                }
                statement = picked
            } catch (error: StatementException) {
                message = error.problem.message
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Cada provedor de documentos falha com a exceção que quiser.
                message = "Não foi possível ler o arquivo."
            }
        }
    }

    fun importStatement(batch: ImportBatch, plan: ImportPlan, keepBalance: Boolean) {
        if (busy) return
        busy = true
        run(
            onDone = {
                busy = false
                statement = null
                message = "Importação concluída."
            },
            onError = { busy = false },
        ) { import(batch, plan, keepBalance, LocalDate.now()) }
    }

    fun prepareExport(password: CharArray) {
        message = "Preparando o backup…"
        run {
            pendingExport = export(password)
            exportName = "backup-financeiro-${LocalDate.now()}.afbk"
        }
    }
    fun exportText(content: String, name: String) {
        pendingExport = content.encodeToByteArray()
        exportName = name
    }

    fun writeExport(uri: Uri) {
        val content = pendingExport
        if (content == null) {
            // O processo foi encerrado enquanto o seletor estava aberto.
            message = "O arquivo se perdeu. Exporte de novo."
            return
        }
        pendingExport = null
        viewModelScope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val output = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException()
                    output.use { it.write(content) }
                }
                "Arquivo salvo."
            } catch (error: IOException) {
                "Não foi possível gravar o arquivo."
            }
        }
    }

    fun readBackup(uri: Uri) {
        viewModelScope.launch {
            val content = try {
                withContext(Dispatchers.IO) {
                    val input = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IOException()
                    input.use { it.readNBytesCompat(MAX_BACKUP_BYTES + 1) }
                }
            } catch (error: IOException) {
                null
            }
            when {
                content == null -> message = "Não foi possível ler o arquivo."
                content.size > MAX_BACKUP_BYTES -> message = "O arquivo é grande demais para ser um backup."
                else -> restoreContent = content
            }
        }
    }
}

// InputStream.readNBytes só existe a partir da API 33.
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (output.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - output.size()))
        if (read < 0) break
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}
