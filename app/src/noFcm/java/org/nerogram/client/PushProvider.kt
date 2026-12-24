package org.nerogram.client

internal object PushProvider {
    const val configured = false
    fun token(callback: (String) -> Unit) = Unit
}
