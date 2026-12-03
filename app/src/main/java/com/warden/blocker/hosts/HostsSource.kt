package com.warden.blocker.hosts

/**
 * One imported blocklist. The domains themselves live in a plain text file
 * (`filesDir/hostlists/<id>.txt`, one per line); this is just the metadata.
 *
 * @param url https source for downloadable lists, null for files picked from the phone.
 * @param activeFrom/activeUntil epoch millis the list blocks from / until (null = no limit).
 */
data class HostsSource(
    val id: String,
    val name: String,
    val url: String?,
    val enabled: Boolean = true,
    val domainCount: Int = 0,
    val updatedAt: Long = 0L,
    val lastError: String? = null,
    val activeFrom: Long? = null,
    val activeUntil: Long? = null,
)

/** Progress of a running import, for the UI. [totalBytes] is -1 when unknown. */
data class ImportProgress(
    val sourceName: String,
    val bytesRead: Long = 0,
    val totalBytes: Long = -1,
    val domains: Int = 0,
)

/** Ready-made lists offered with one tap; [group] is the source they are shown under. */
data class HostsTemplate(
    val name: String,
    val description: String,
    val url: String,
    val group: HostsTemplateGroup = HostsTemplateGroup.STEVENBLACK,
)

/** Where a group of ready-made lists comes from, with its licence (shown above its chips). */
enum class HostsTemplateGroup(val title: String, val note: String) {
    STEVENBLACK("StevenBlack", "github.com/StevenBlack/hosts · MIT. The add-ons work on top of Unified."),
    OISD("OISD", "oisd.nl · GPL-3.0. Pick one: Big already contains Small."),
    HAGEZI("hagezi", "github.com/hagezi/dns-blocklists · GPL-3.0. Pick one tier: each contains the one before."),
}

object HostsTemplates {
    private const val BASE = "https://raw.githubusercontent.com/StevenBlack/hosts/master/"
    private const val HAGEZI = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/"

    /**
     * hagezi's "Encrypted DNS/VPN/Tor/Proxy Bypass" list (GPL-3.0, github.com/hagezi/dns-blocklists),
     * plain domains. The old `hosts/` folder is gone; this is the "Wildcard Domains" variant.
     * GitHub's update hosts are never taken from it ([NeverBlockHosts]).
     */
    const val VPN_BYPASS_URL = HAGEZI + "doh-vpn-proxy-bypass-onlydomains.txt"
    const val VPN_BYPASS_NAME = "VPN, proxy & DoH bypass"

    /**
     * "Unified" is the base list (first: the setup wizard offers it); the StevenBlack others are
     * add-ons (the `-only` variants), so combining them never downloads the base list twice.
     * OISD and hagezi are whole blocklists of their own; their "wildcard, domains only" files are
     * used (one domain per line, blocking it with its subdomains), the smallest download of each.
     * Sizes are approximate (Dec 2026) and only a guide; the real count shows after the import.
     */
    val ALL = listOf(
        HostsTemplate("StevenBlack Unified", "Ads & malware (~80k domains)", BASE + "hosts"),
        HostsTemplate("Fake news", "StevenBlack add-on", BASE + "alternates/fakenews-only/hosts"),
        HostsTemplate("Gambling", "StevenBlack add-on", BASE + "alternates/gambling-only/hosts"),
        HostsTemplate("Adult content", "StevenBlack add-on", BASE + "alternates/porn-only/hosts"),
        HostsTemplate("Social media", "StevenBlack add-on", BASE + "alternates/social-only/hosts"),
        HostsTemplate(
            "OISD Small", "Ads & trackers, rarely breaks anything (~64k domains) · OISD, GPL-3.0",
            "https://small.oisd.nl/domainswild2", HostsTemplateGroup.OISD,
        ),
        HostsTemplate(
            "OISD Big", "Ads, trackers, malware & phishing (~210k domains) · OISD, GPL-3.0",
            "https://big.oisd.nl/domainswild2", HostsTemplateGroup.OISD,
        ),
        HostsTemplate(
            "hagezi Light", "Basic: ads, trackers & telemetry (~80k domains) · hagezi, GPL-3.0",
            HAGEZI + "light-onlydomains.txt", HostsTemplateGroup.HAGEZI,
        ),
        HostsTemplate(
            "hagezi Normal", "All-round protection (~180k domains) · hagezi, GPL-3.0",
            HAGEZI + "multi-onlydomains.txt", HostsTemplateGroup.HAGEZI,
        ),
        HostsTemplate(
            "hagezi Pro", "Stricter, may break a few sites (~225k domains) · hagezi, GPL-3.0",
            HAGEZI + "pro-onlydomains.txt", HostsTemplateGroup.HAGEZI,
        ),
        HostsTemplate(
            VPN_BYPASS_NAME,
            "VPN, proxy & encrypted-DNS sites (~17k) · hagezi, GPL-3.0",
            VPN_BYPASS_URL, HostsTemplateGroup.HAGEZI,
        ),
    )
}
