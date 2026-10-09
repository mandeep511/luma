package app.luma.feature.settings.wardrobe

import java.net.URI

/** Address classes of the Add provider sheet (docs/design/settings.md section 2.5, point 6). */
enum class AddressClass {
    /** Nothing typed yet. */
    Empty,
    Https,
    Localhost,

    /** RFC 1918, `.local` or CGNAT 100.64/10 over plain http: needs the one-time confirmation. */
    Lan,

    /** Plain http to the internet: refused. */
    PublicHttp,
    Invalid,
}

object NetworkPolicy {
    fun classify(address: String): AddressClass {
        val raw = address.trim()
        if (raw.isEmpty()) return AddressClass.Empty
        val uri = runCatching { URI(raw) }.getOrNull() ?: return AddressClass.Invalid
        val host = uri.host?.lowercase() ?: return AddressClass.Invalid
        return when (uri.scheme?.lowercase()) {
            "https" -> AddressClass.Https
            "http" ->
                when {
                    isLocalhost(host) -> AddressClass.Localhost
                    isLan(host) -> AddressClass.Lan
                    else -> AddressClass.PublicHttp
                }
            else -> AddressClass.Invalid
        }
    }

    fun hostOf(address: String): String =
        runCatching { URI(address.trim()).host }.getOrNull() ?: address.trim()

    /** Help line under the Address field. */
    fun help(c: AddressClass): String? =
        when (c) {
            AddressClass.Https -> "Encrypted"
            AddressClass.Localhost -> "This phone · not encrypted, stays on the phone"
            AddressClass.Lan -> "Your network · not encrypted"
            else -> null
        }

    fun error(c: AddressClass): String? =
        when (c) {
            AddressClass.PublicHttp ->
                "Use https:// for servers on the internet. Plain http:// works only on your own network."
            AddressClass.Invalid -> "That doesn't look like an address. Start with https://"
            else -> null
        }

    /** The key is optional for servers on this phone or this network. */
    fun keyOptional(c: AddressClass): Boolean = c == AddressClass.Localhost || c == AddressClass.Lan

    private fun isLocalhost(host: String): Boolean =
        host == "localhost" || host == "::1" || host == "[::1]" || host.startsWith("127.")

    private fun isLan(host: String): Boolean {
        if (host.endsWith(".local")) return true
        val p = host.split('.')
        if (p.size != 4) return false
        val n = p.map { it.toIntOrNull() ?: return false }
        if (n.any { it !in 0..255 }) return false
        return n[0] == 10 ||
            (n[0] == 172 && n[1] in 16..31) ||
            (n[0] == 192 && n[1] == 168) ||
            (n[0] == 100 && n[1] in 64..127)
    }
}
