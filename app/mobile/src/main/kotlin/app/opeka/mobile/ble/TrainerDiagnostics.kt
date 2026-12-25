package app.opeka.mobile.ble

/** Raw values for the checklist in docs/trainer.md section 9. Shown on screen only, never logged (SYS-15). */
data class TrainerDiagnostics(
    val feature: ByteArray? = null,
    val powerRange: ByteArray? = null,
    val packets: List<Packet> = emptyList(),
    val lastReplyMs: Long? = null,
    val slowestReplyMs: Long? = null,
) {
    class Packet(val atMs: Long, val bytes: ByteArray)

    /** One item per line. Packet times count from the first packet. */
    fun asText(): String = buildString {
        appendLine("2ACC: ${feature.hex()}")
        appendLine("2AD8: ${powerRange.hex()}")
        appendLine("Reply: last ${lastReplyMs ?: "--"} ms, slowest ${slowestReplyMs ?: "--"} ms")
        val start = packets.firstOrNull()?.atMs ?: 0
        packets.forEach { appendLine("+${it.atMs - start} ms: ${it.bytes.hex()}") }
    }.trimEnd()

    companion object {
        const val PACKETS_KEPT = 20

        private fun ByteArray?.hex() = this?.joinToString(" ") { "%02X".format(it) } ?: "not read"
    }
}
