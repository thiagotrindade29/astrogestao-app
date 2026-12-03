package com.example

import com.example.data.remote.WorkspaceRecoveryPolicy
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkspaceRecoveryPolicyTest {

    private fun firestoreError(code: Code) = FirebaseFirestoreException("erro $code", code)

    @Test
    fun `casa apagada ou acesso negado permite criar casa nova`() {
        assertTrue(WorkspaceRecoveryPolicy.canReplaceActiveHousehold(firestoreError(Code.PERMISSION_DENIED)))
        assertTrue(WorkspaceRecoveryPolicy.canReplaceActiveHousehold(firestoreError(Code.NOT_FOUND)))
    }

    @Test
    fun `erro embrulhado em outra excecao ainda e reconhecido`() {
        val wrapped = RuntimeException("falha", firestoreError(Code.PERMISSION_DENIED))
        assertTrue(WorkspaceRecoveryPolicy.canReplaceActiveHousehold(wrapped))
    }

    @Test
    fun `falha de rede nunca troca a casa da familia`() {
        listOf(
            Code.UNAVAILABLE,
            Code.DEADLINE_EXCEEDED,
            Code.UNKNOWN,
            Code.INTERNAL,
            Code.RESOURCE_EXHAUSTED,
            Code.ABORTED,
            Code.UNAUTHENTICATED
        ).forEach { code ->
            assertFalse(
                "codigo $code nao deveria permitir criar casa nova",
                WorkspaceRecoveryPolicy.canReplaceActiveHousehold(firestoreError(code))
            )
        }
        assertFalse(WorkspaceRecoveryPolicy.canReplaceActiveHousehold(IOException("sem rede")))
    }
}
