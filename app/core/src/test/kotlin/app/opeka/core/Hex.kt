package app.opeka.core

/** Reads bytes written as in docs/trainer.md, for example `80 05 01`. */
fun hex(text: String): ByteArray =
    text.split(" ").filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()
