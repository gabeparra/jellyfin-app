package dev.gabeparra.shieldfin.ui

sealed interface Loadable<out T> {
    data object Loading : Loadable<Nothing>
    data class Ready<T>(val value: T) : Loadable<T>
    data class Failed(val error: Throwable) : Loadable<Nothing>
}

/** A short message for an error the user can do something about. */
fun Throwable.userMessage(): String = when {
    this is java.net.UnknownHostException -> "Can't find that server. Check the address."
    this is java.net.ConnectException -> "The server isn't answering. Is Jellyfin running?"
    this is java.net.SocketTimeoutException -> "The server took too long to answer."
    message?.contains("401") == true -> "Wrong username or password."
    else -> message ?: javaClass.simpleName
}
