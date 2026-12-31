package com.riyadm.syncpipit.data

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

internal object Pbkdf2 {
    const val ALGORITHM = "PBKDF2WithHmacSHA256"

    fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
