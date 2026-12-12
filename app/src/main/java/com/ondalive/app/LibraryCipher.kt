package com.ondalive.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object LibraryCipher {
    private const val KeyAlias = "onda.library.v1"
    private const val Keystore = "AndroidKeyStore"
    private const val IvBytes = 12
    private const val TagBits = 128
    private const val Transformation = "AES/GCM/NoPadding"
    private val header = "ONDA1\n".toByteArray(Charsets.US_ASCII)

    fun encrypt(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(Transformation)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        if (cipher.iv.size != IvBytes) throw GeneralSecurityException("Invalid library encryption parameters")
        cipher.updateAAD(header)
        return header + cipher.iv + cipher.doFinal(data)
    }

    fun decrypt(data: ByteArray): ByteArray {
        val body = header.size + IvBytes
        if (data.size < header.size || header.indices.any { data[it] != header[it] }) return data
        if (data.size < body + TagBits / 8) throw GeneralSecurityException("Incomplete encrypted library")
        val cipher = Cipher.getInstance(Transformation)
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(TagBits, data, header.size, IvBytes))
        cipher.updateAAD(header)
        return cipher.doFinal(data, body, data.size - body)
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
