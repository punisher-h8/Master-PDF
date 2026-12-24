package com.example.sync

private val IPV4 = Regex("""(0|[1-9]\d{0,2})(\.(0|[1-9]\d{0,2})){3}""")

/**
 * Whether [host] is an IPv4 address of a local network, written out: `SyncServer.IsPrivate` on the PC
 * side, and link-local. Names are never accepted, so nothing is ever looked up.
 */
fun isLanAddress(host: String): Boolean {
    if (!IPV4.matches(host)) return false
    val (a, b, c, d) = host.split('.').map { it.toInt() }
    if (maxOf(a, b, c, d) > 255) return false
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
}
