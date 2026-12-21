package com.cwmoriarty.silvercast.service

data class NetworkInterfaceCandidate(
    val interfaceName: String,
    val ipv4Address: String
)

object NetworkAddressSelector {
    private val preferredPrefixes = listOf("wlan", "eth", "en")
    private val deprioritizedPrefixes = listOf("tun", "tap", "ppp", "rmnet", "ccmni", "dummy", "lo")

    fun selectPreferredIpv4(candidates: List<NetworkInterfaceCandidate>): String {
        if (candidates.isEmpty()) return "127.0.0.1"
        return candidates
            .sortedBy { score(it) }
            .first()
            .ipv4Address
    }

    private fun score(candidate: NetworkInterfaceCandidate): Int {
        val name = candidate.interfaceName.lowercase()
        val isPrivateLan = isPrivateIpv4(candidate.ipv4Address)
        return when {
            preferredPrefixes.any { name.startsWith(it) } && isPrivateLan -> 0
            preferredPrefixes.any { name.startsWith(it) } -> 1
            deprioritizedPrefixes.any { name.startsWith(it) } -> 4
            isPrivateLan -> 2
            else -> 3
        }
    }

    private fun isPrivateIpv4(ip: String): Boolean {
        return ip.startsWith("192.168.") ||
            ip.startsWith("10.") ||
            (ip.startsWith("172.") && (ip.split('.').getOrNull(1)?.toIntOrNull() in 16..31))
    }
}
