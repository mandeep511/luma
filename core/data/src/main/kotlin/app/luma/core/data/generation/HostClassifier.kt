package app.luma.core.data.generation

import app.luma.core.model.NetworkClass

/**
 * Address classes for the cleartext policy (generation-providers.md section 3.2, DG2). Pure string
 * parsing: no DNS, no `java.net` (network types stay in `:core:generation-remote`). The remote
 * module applies the same classifier to resolved addresses, so a hostname cannot point HTTP at a
 * public address.
 */
object HostClassifier {
    enum class HostClass {
        /** `localhost`, `127.0.0.0/8`, `::1`. HTTP allowed. */
        Localhost,
        /**
         * RFC 1918, link-local, Tailscale CGNAT `100.64.0.0/10`, IPv6 ULA/link-local, `*.local`.
         */
        Lan,
        /** Everything else, including unresolved plain hostnames. HTTPS only. */
        Public,
    }

    fun classify(rawHost: String): HostClass {
        val host = rawHost.trim().lowercase().removePrefix("[").removeSuffix("]").removeSuffix(".")
        if (host.isEmpty()) return HostClass.Public
        if (host == "localhost" || host.endsWith(".localhost")) return HostClass.Localhost
        parseIpv4(host)?.let {
            return classifyIpv4(it)
        }
        if (':' in host) return classifyIpv6(host)
        if (host.endsWith(".local")) return HostClass.Lan
        return HostClass.Public
    }

    /** True for addresses whose literal (not a DNS name) is localhost or LAN. */
    fun isLiteralAddress(rawHost: String): Boolean {
        val host = rawHost.trim().removePrefix("[").removeSuffix("]")
        return parseIpv4(host) != null || ':' in host
    }

    fun networkClassOf(scheme: String, host: String): NetworkClass =
        when (classify(host)) {
            HostClass.Localhost -> NetworkClass.Localhost
            HostClass.Lan ->
                if (scheme.equals("http", true)) NetworkClass.LanHttp else NetworkClass.PublicHttps
            HostClass.Public -> NetworkClass.PublicHttps
        }

    private fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for (i in 0 until 4) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            val v = p.toInt()
            if (v > 255) return null
            out[i] = v
        }
        return out
    }

    private fun classifyIpv4(a: IntArray): HostClass =
        when {
            a[0] == 127 -> HostClass.Localhost
            a[0] == 10 -> HostClass.Lan
            a[0] == 172 && a[1] in 16..31 -> HostClass.Lan
            a[0] == 192 && a[1] == 168 -> HostClass.Lan
            a[0] == 169 && a[1] == 254 -> HostClass.Lan
            a[0] == 100 && a[1] in 64..127 -> HostClass.Lan
            else -> HostClass.Public
        }

    private fun classifyIpv6(host: String): HostClass {
        val h = host.substringBefore('%') // zone id
        if (h == "::1" || h == "0:0:0:0:0:0:0:1") return HostClass.Localhost
        if (h.startsWith("::ffff:")) {
            parseIpv4(h.removePrefix("::ffff:"))?.let {
                return classifyIpv4(it)
            }
        }
        val first = h.substringBefore(':')
        if (first.length != 4 || !first.all { it in '0'..'9' || it in 'a'..'f' })
            return HostClass.Public
        return when {
            first.startsWith("fc") || first.startsWith("fd") -> HostClass.Lan // fc00::/7 ULA
            first.startsWith("fe8") ||
                first.startsWith("fe9") ||
                first.startsWith("fea") ||
                first.startsWith("feb") -> HostClass.Lan // fe80::/10 link-local
            else -> HostClass.Public
        }
    }
}
