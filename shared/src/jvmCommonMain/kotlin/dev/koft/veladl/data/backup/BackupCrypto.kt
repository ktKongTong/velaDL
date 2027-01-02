package dev.koft.veladl.data.backup

import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupPassphraseRequiredException : IllegalStateException("该备份已加密，请输入口令")
class BackupWrongPassphraseException : IllegalStateException("解密失败，口令错误或文件已损坏")

object BackupCrypto {
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"

    private val random = SecureRandom()

    fun isEncryptedBackup(rawJson: String, json: Json): Boolean {
        val envelope = parseEnvelope(rawJson, json)
        return envelope.encrypted
    }

    fun encode(
        payload: BackupPayload,
        passphrase: String?,
        json: Json,
    ): String {
        val cleanPassphrase = passphrase?.takeIf { it.isNotEmpty() }
        val envelope = if (cleanPassphrase == null) {
            BackupEnvelope(
                format = BACKUP_FORMAT,
                schemaVersion = BACKUP_SCHEMA_VERSION,
                encrypted = false,
                payload = payload,
            )
        } else {
            val plainBytes = json.encodeToString(BackupPayload.serializer(), payload)
                .toByteArray(Charsets.UTF_8)
            val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
            val iv = ByteArray(IV_BYTES).also(random::nextBytes)
            val key = deriveKey(cleanPassphrase, salt)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM).apply {
                init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            val encryptedBytes = cipher.doFinal(plainBytes)
            val encoder = Base64.getEncoder()
            BackupEnvelope(
                format = BACKUP_FORMAT,
                schemaVersion = BACKUP_SCHEMA_VERSION,
                encrypted = true,
                salt = encoder.encodeToString(salt),
                iv = encoder.encodeToString(iv),
                ciphertext = encoder.encodeToString(encryptedBytes),
            )
        }
        return json.encodeToString(BackupEnvelope.serializer(), envelope)
    }

    fun decode(
        rawJson: String,
        passphrase: String?,
        json: Json,
    ): BackupPayload {
        val envelope = parseEnvelope(rawJson, json)
        if (!envelope.encrypted) {
            return envelope.payload ?: throw IllegalStateException("备份文件缺少配置内容")
        }
        val cleanPassphrase = passphrase?.takeIf { it.isNotEmpty() }
            ?: throw BackupPassphraseRequiredException()
        val saltB64 = envelope.salt?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("加密备份缺少 salt")
        val ivB64 = envelope.iv?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("加密备份缺少 iv")
        val cipherB64 = envelope.ciphertext?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("加密备份缺少密文")

        val decoder = Base64.getDecoder()
        val plainBytes = try {
            val salt = decoder.decode(saltB64)
            val iv = decoder.decode(ivB64)
            val cipherBytes = decoder.decode(cipherB64)
            val key = deriveKey(cleanPassphrase, salt)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            cipher.doFinal(cipherBytes)
        } catch (_: AEADBadTagException) {
            throw BackupWrongPassphraseException()
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("备份文件编码格式无效: ${e.message}")
        }

        val payloadJson = plainBytes.toString(Charsets.UTF_8)
        return runCatching {
            json.decodeFromString(BackupPayload.serializer(), payloadJson)
        }.getOrElse {
            throw IllegalStateException("解密后的配置内容无法解析")
        }
    }

    private fun parseEnvelope(rawJson: String, json: Json): BackupEnvelope {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) throw IllegalStateException("备份文件为空")
        val envelope = runCatching {
            json.decodeFromString(BackupEnvelope.serializer(), trimmed)
        }.getOrElse {
            throw IllegalStateException("不是有效的 velaDL 备份文件")
        }
        if (envelope.format != BACKUP_FORMAT) {
            throw IllegalStateException("不支持的备份格式：${envelope.format}")
        }
        if (envelope.schemaVersion > BACKUP_SCHEMA_VERSION) {
            throw IllegalStateException("备份版本（v${envelope.schemaVersion}）高于当前应用支持的版本（v$BACKUP_SCHEMA_VERSION）")
        }
        return envelope
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, KDF_ITERATIONS, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            val keyBytes = factory.generateSecret(spec).encoded
            return SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
