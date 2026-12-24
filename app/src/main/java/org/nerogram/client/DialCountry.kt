package org.nerogram.client

import java.util.Locale

internal data class DialCountry(val code: String, val iso: String, val english: String, val pattern: String) {
    val name = Locale.Builder().setRegion(iso).build().getDisplayCountry(Locale.SIMPLIFIED_CHINESE).takeUnless { it == iso || it.isBlank() } ?: english
    override fun toString() = "$name    +$code"
    fun matches(q: String) = name.contains(q) || english.contains(q, true) || iso.equals(q, true) || code.startsWith(q.removePrefix("+"))
    companion object {
        fun parse(line: String): DialCountry {
            val parts = line.split(';')
            return DialCountry(parts[0], parts[1], parts[2], parts.getOrNull(3).orEmpty())
        }
    }
}

internal fun List<DialCountry>.forCode(code: String, preferred: String): DialCountry? {
    val matches = filter { it.code == code }
    val default = when (code) { "1" -> "US"; "7" -> "RU"; "599" -> "CW"; else -> null }
    return matches.find { it.iso == preferred } ?: matches.find { it.iso == default } ?: matches.firstOrNull()
}

internal fun List<DialCountry>.splitPhone(value: String, preferred: String): Pair<DialCountry, String>? {
    val digits = phoneNumber("", value)?.removePrefix("+") ?: return null
    val code = filter { digits.startsWith(it.code) }.maxByOrNull { it.code.length }?.code ?: return null
    return (forCode(code, preferred) ?: return null) to digits.removePrefix(code)
}

internal fun phoneNumber(prefix: String, input: String): String? {
    val clean = input.trim().filterNot { it.isWhitespace() || it in "()-" }
    if (clean.isEmpty()) return null
    val digits = if (clean.startsWith('+')) clean.drop(1) else prefix + clean
    return if (digits.length in 5..15 && digits.first() != '0' && digits.all { it in '0'..'9' }) "+$digits" else null
}
