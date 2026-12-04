package com.example.data.remote

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write")
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()

    val isDebug = com.example.BuildConfig.DEBUG
    val safeEmail = if (isDebug) currentUser?.email else currentUser?.email?.let { "***" }

    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", if (isDebug) provider.email else provider.email?.let { "***" })
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", safeEmail)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    if (isDebug) {
        Log.e("FirestoreError", "Firestore Error: $jsonString")
    } else {
        // Em release o Logcat não leva UID, e-mail nem caminho do documento.
        val code = (rootError as? FirebaseFirestoreException)?.code?.name ?: rootError.javaClass.simpleName
        Log.e("FirestoreError", "Firestore Error: op=${operationType.value} code=$code")
    }
    return jsonString
}

/**
 * Decide se o app pode trocar a casa ativa do usuário por uma nova.
 *
 * Só quando o servidor responde que a casa não existe ou que o acesso foi negado
 * (o usuário foi removido, ou a casa foi apagada: as regras negam leitura de casa
 * inexistente). Qualquer outra falha (sem internet, tempo esgotado, servidor
 * indisponível) não diz nada sobre a casa, e criar outra tiraria o usuário da casa
 * da família.
 */
object WorkspaceRecoveryPolicy {
    fun canReplaceActiveHousehold(error: Throwable): Boolean {
        val code = (error.unwrapFirestoreException() as? FirebaseFirestoreException)?.code
        return code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
            code == FirebaseFirestoreException.Code.NOT_FOUND
    }
}

/** Quem fica com a casa quando o dono exclui a conta. */
object AccountDeletionPolicy {
    /**
     * O morador mais antigo depois de quem sai (memberUids guarda a ordem de entrada),
     * ou null se não sobra ninguém e a casa pode ser apagada.
     */
    fun nextOwnerUid(memberUids: List<String>, leavingUid: String): String? =
        memberUids.firstOrNull { it.isNotBlank() && it != leavingUid }
}

class WorkspaceUnavailableException(cause: Throwable) : Exception(
    "Não foi possível falar com a nuvem agora. Nenhum dado foi alterado. " +
        "Confira a internet e toque em Tentar novamente.",
    cause
)

fun Throwable.unwrapFirestoreException(): Throwable {
    val firestoreError = generateSequence(this) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()
    return firestoreError ?: this
}
