package com.example.sync

/** The PC's address as the user typed it. [port] is null if none was given. */
data class PcAddress(val host: String, val port: Int?) {

    /** What to try, in order. Without a port, the saved one and then those the PC takes. */
    fun endpoints(savedPort: Int): List<PcEndpoint> {
        val ports = port?.let(::listOf) ?: (listOf(savedPort) + PcDiscovery.PC_PORTS).distinct()
        return ports.map { PcEndpoint(host, it) }
    }

    companion object {
        /**
         * Reads "192.168.100.3" or "192.168.100.3:53317", in any digits. Null for anything that is
         * not an address of a local network.
         */
        fun parse(text: String): PcAddress? {
            val plain = text.mapNotNull { char ->
                when {
                    char.isDigit() -> '0' + Character.digit(char, 10)
                    char == '٫' -> '.' // The decimal separator of an Arabic keyboard.
                    // Spaces, and the invisible marks that come along with right-to-left text.
                    char.isWhitespace() || char.category == CharCategory.FORMAT -> null
                    else -> char
                }
            }.joinToString("")
            val parts = plain.split(':')
            if (parts.size > 2 || !isLanAddress(parts[0])) return null
            if (parts.size == 1) return PcAddress(parts[0], null)
            val port = parts[1].takeIf { digits -> digits.all { it in '0'..'9' } }?.toIntOrNull()
            return if (port != null && port in 1..65535) PcAddress(parts[0], port) else null
        }
    }
}
