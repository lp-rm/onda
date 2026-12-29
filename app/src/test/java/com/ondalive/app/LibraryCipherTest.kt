package com.ondalive.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

class LibraryCipherTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun largeLibrarySurvivesReopening() {
        val data = ByteArray(5 * 1024 * 1024) { (it * 31 + (it ushr 8)).toByte() }
        val saved = LibraryCipher.encrypt(data, key)
        assertArrayEquals(data, LibraryCipher.decrypt(saved, key))
    }

    @Test fun readsExistingLibraries() {
        val data = """{"playlists":[]}""".toByteArray()
        val header = "ONDA1\n".toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(header)
        val saved = header + cipher.iv + cipher.doFinal(data)
        assertArrayEquals(data, LibraryCipher.decrypt(saved, key))
        assertArrayEquals(data, LibraryCipher.decrypt(data))
    }

    @Test fun damagedOrTruncatedLibraryIsRejected() {
        val saved = LibraryCipher.encrypt("{}".toByteArray(), key)
        assertThrows(GeneralSecurityException::class.java) {
            LibraryCipher.decrypt(saved.copyOf(20), key)
        }
        saved[saved.lastIndex] = (saved.last().toInt() xor 1).toByte()
        assertThrows(GeneralSecurityException::class.java) { LibraryCipher.decrypt(saved, key) }
    }
}
