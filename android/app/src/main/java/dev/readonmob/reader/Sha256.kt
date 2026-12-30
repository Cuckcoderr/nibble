package dev.readonmob.reader

internal fun ByteArray.toSha256Hex(): String = joinToString("") { "%02x".format(it) }
