package com.ondalive.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object LibraryCipher {
    private const val KeyAlias = "onda.library.v1"
    private const val Keystore = "AndroidKeyStore"
    private const val IvBytes = 12
    private const val TagBits = 128
    private const val Transformation = "AES/GCM/NoPadding"
    private const val KeyBytes = 32
    private const val WrappedBytes = IvBytes + KeyBytes + TagBits / 8
    private val legacy = "ONDA1\n".toByteArray(Charsets.US_ASCII)
    private val header = "ONDA2\n".toByteArray(Charsets.US_ASCII)

    // Some TV Keystores fail to reopen large GCM messages. Wrap only a fresh data key.
    fun encrypt(data: ByteArray, wrappingKey: SecretKey = key(create = true)): ByteArray {
        val dataKey = KeyGenerator.getInstance("AES").apply { init(KeyBytes * 8) }.generateKey()
        return header + seal(dataKey.encoded, wrappingKey) + seal(data, dataKey)
    }

    private fun seal(data: ByteArray, secret: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(Transformation)
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        if (cipher.iv.size != IvBytes) throw GeneralSecurityException("Invalid library encryption parameters")
        cipher.updateAAD(header)
        return cipher.iv + cipher.doFinal(data)
    }

    fun decrypt(data: ByteArray, wrappingKey: SecretKey? = null): ByteArray {
        val version = data.copyOfRange(0, minOf(header.size, data.size))
        val wrapped = when {
            version.contentEquals(header) -> WrappedBytes
            version.contentEquals(legacy) -> 0
            else -> return data
        }
        val payload = version.size + wrapped
        if (data.size < payload + IvBytes + TagBits / 8) throw GeneralSecurityException("Incomplete encrypted library")
        val master = wrappingKey ?: key(create = false)
        val secret = if (wrapped == 0) master else SecretKeySpec(
            open(data, version.size, payload, master, version), "AES"
        )
        return open(data, payload, data.size, secret, version)
    }

    private fun open(data: ByteArray, start: Int, end: Int, secret: SecretKey, version: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(Transformation)
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(TagBits, data, start, IvBytes))
        cipher.updateAAD(version)
        return cipher.doFinal(data, start + IvBytes, end - start - IvBytes)
    }

    @Synchronized
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance(Keystore).apply { load(null) }
        (store.getKey(KeyAlias, null) as? SecretKey)?.let { return it }
        if (!create) throw GeneralSecurityException("Missing library encryption key")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, Keystore).run {
            init(
                KeyGenParameterSpec.Builder(KeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }
}
