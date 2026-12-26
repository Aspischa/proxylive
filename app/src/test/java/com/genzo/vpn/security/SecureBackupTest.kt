package com.genzo.vpn.security

import org.junit.Assert.assertEquals
import org.junit.Test

class SecureBackupTest {
    @Test
    fun encryptsAndDecryptsWithPassword() {
        val encoded = SecureBackup.encrypt("{\"profiles\":[]}", "correct horse battery staple")
        assertEquals("{\"profiles\":[]}", SecureBackup.decrypt(encoded, "correct horse battery staple"))
    }

    @Test(expected = SecurityException::class)
    fun rejectsWrongPassword() {
        val encoded = SecureBackup.encrypt("secret", "correct horse battery staple")
        SecureBackup.decrypt(encoded, "wrong password")
    }
}
