package br.com.assistentefinanceiro.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A chave do banco não pôde ser lida. O banco não é tocado. */
class DatabaseKeyException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Guarda a chave do banco cifrada por uma chave do Android Keystore, que não sai do aparelho.
 * O arquivo fica em `noBackupFilesDir`: fora do aparelho ele não serve para nada.
 */
internal class DatabaseKeyStore(context: Context, databaseName: String) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "$databaseName.key"))

    /**
     * Sem banco, uma chave ilegível não protege nada e é trocada (ex.: primeira gravação
     * interrompida). Com banco, qualquer problema na chave vira erro e nada é recriado.
     * A trava evita que duas aberturas simultâneas gerem chaves diferentes.
     */
    fun getOrCreate(databaseExists: Boolean): ByteArray = synchronized(LOCK) {
        when {
            databaseExists && !file.baseFile.exists() ->
                throw DatabaseKeyException("O banco existe, mas a chave sumiu.")
            databaseExists -> read()
            file.baseFile.exists() -> try {
                read()
            } catch (ignored: DatabaseKeyException) {
                create()
            }
            else -> create()
        }
    }

    private fun create(): ByteArray {
        val key = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
        val wrapper = existingWrappingKey() ?: newWrappingKey()
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, wrapper) }
        val content = cipher.iv + cipher.doFinal(key)
        val stream = file.startWrite()
        try {
            stream.write(content)
            file.finishWrite(stream)
        } catch (error: IOException) {
            file.failWrite(stream)
            throw error
        }
        // finishWrite não avisa quando falha; confere antes de cifrar um banco com esta chave.
        if (!read().contentEquals(key)) throw DatabaseKeyException("A chave não foi gravada.")
        return key
    }

    private fun read(): ByteArray = try {
        val content = file.readFully()
        if (content.size <= IV_BYTES) throw DatabaseKeyException("Arquivo de chave incompleto.")
        val wrapper = existingWrappingKey()
            ?: throw DatabaseKeyException("A chave do Keystore não existe mais.")
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, wrapper, GCMParameterSpec(TAG_BITS, content, 0, IV_BYTES))
        }
        cipher.doFinal(content, IV_BYTES, content.size - IV_BYTES)
    } catch (error: GeneralSecurityException) {
        throw DatabaseKeyException("Não foi possível decifrar a chave do banco.", error)
    } catch (error: IOException) {
        throw DatabaseKeyException("Não foi possível ler o arquivo de chave.", error)
    } catch (error: ProviderException) {
        throw DatabaseKeyException("O Android Keystore falhou.", error)
    }

    private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun existingWrappingKey(): SecretKey? = keyStore().getKey(ALIAS, null) as SecretKey?

    private fun newWrappingKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }
    private companion object {
        val LOCK = Any()
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "database_key_wrapper"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BYTES = 32
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
