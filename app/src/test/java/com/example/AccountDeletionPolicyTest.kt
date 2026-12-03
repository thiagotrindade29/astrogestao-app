package com.example

import com.example.data.remote.AccountDeletionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountDeletionPolicyTest {

    @Test
    fun `posse vai para o morador mais antigo depois do dono`() {
        assertEquals("bob", AccountDeletionPolicy.nextOwnerUid(listOf("alice", "bob", "carol"), "alice"))
    }

    @Test
    fun `dono que entrou depois nao muda a ordem dos outros`() {
        assertEquals("bob", AccountDeletionPolicy.nextOwnerUid(listOf("bob", "alice", "carol"), "alice"))
    }

    @Test
    fun `dono sozinho apaga a casa`() {
        assertNull(AccountDeletionPolicy.nextOwnerUid(listOf("alice"), "alice"))
        assertNull(AccountDeletionPolicy.nextOwnerUid(listOf("alice", ""), "alice"))
    }
}
