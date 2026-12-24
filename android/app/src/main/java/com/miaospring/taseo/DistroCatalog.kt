package com.miaospring.taseo

import java.util.Locale
import java.util.TimeZone

enum class PackageManagerFamily(val label: String) {
    APT("apt"),
    DNF("dnf"),
    PACMAN("pacman"),
    ZYPPER("zypper")
}

data class DistroSpec(
    val id: String,
    val displayName: String,
    val shortName: String,
    val family: PackageManagerFamily,
    val lxcDistro: String,
    /** Fixed release slug (e.g. "trixie") or null to dynamically resolve newest numeric/stable release (e.g. Fedora). */
    val lxcRelease: String?,
    val approxDownloadMb: Int,
    val recommended: Boolean,
    val badgeColorHex: String
)

object DistroCatalog {
    const val DEFAULT_DISTRO_ID = "debian-trixie"

    private const val TUNA_LXC_BASE = "https://mirrors.tuna.tsinghua.edu.cn/lxc-images/images"
    private const val OFFICIAL_LXC_BASE = "https://images.linuxcontainers.org/images"

    const val NPMMIRROR_NODE_BASE = "https://npmmirror.com/mirrors/node"
    const val OFFICIAL_NODE_BASE = "https://nodejs.org/dist"

    const val NPMMIRROR_REGISTRY = "https://registry.npmmirror.com"
    const val OFFICIAL_NPM_REGISTRY = "https://registry.npmjs.org"

    val ALL: List<DistroSpec> = listOf(
        // APT family (5)
        DistroSpec(
            id = "debian-trixie",
            displayName = "Debian 13 (Trixie)",
            shortName = "Debian 13",
            family = PackageManagerFamily.APT,
            lxcDistro = "debian",
            lxcRelease = "trixie",
            approxDownloadMb = 86,
            recommended = true,
            badgeColorHex = "#D70A53"
        ),
        DistroSpec(
            id = "debian-bookworm",
            displayName = "Debian 12 (Bookworm)",
            shortName = "Debian 12",
            family = PackageManagerFamily.APT,
            lxcDistro = "debian",
            lxcRelease = "bookworm",
            approxDownloadMb = 82,
            recommended = true,
            badgeColorHex = "#A80030"
        ),
        DistroSpec(
            id = "ubuntu-noble",
            displayName = "Ubuntu 24.04 LTS (Noble)",
            shortName = "Ubuntu 24.04",
            family = PackageManagerFamily.APT,
            lxcDistro = "ubuntu",
            lxcRelease = "noble",
            approxDownloadMb = 123,
            recommended = true,
            badgeColorHex = "#E95420"
        ),
        DistroSpec(
            id = "ubuntu-resolute",
            displayName = "Ubuntu 26.04 LTS (Resolute)",
            shortName = "Ubuntu 26.04",
            family = PackageManagerFamily.APT,
            lxcDistro = "ubuntu",
            lxcRelease = "resolute",
            approxDownloadMb = 121,
            recommended = false,
            badgeColorHex = "#F97316"
        ),
        DistroSpec(
            id = "kali",
            displayName = "Kali Linux (Rolling)",
            shortName = "Kali Linux",
            family = PackageManagerFamily.APT,
            lxcDistro = "kali",
            lxcRelease = "current",
            approxDownloadMb = 120,
            recommended = false,
            badgeColorHex = "#268BEE"
        ),
        // DNF / RPM family (3)
        DistroSpec(
            id = "fedora",
            displayName = "Fedora Linux (Latest)",
            shortName = "Fedora",
            family = PackageManagerFamily.DNF,
            lxcDistro = "fedora",
            lxcRelease = null, // dynamically resolves latest numeric release (e.g. 45)
            approxDownloadMb = 125,
            recommended = false,
            badgeColorHex = "#3C6EB4"
        ),
        DistroSpec(
            id = "rocky-9",
            displayName = "Rocky Linux 9",
            shortName = "Rocky 9",
            family = PackageManagerFamily.DNF,
            lxcDistro = "rockylinux",
            lxcRelease = "9",
            approxDownloadMb = 76,
            recommended = false,
            badgeColorHex = "#10B981"
        ),
        DistroSpec(
            id = "alma-9",
            displayName = "AlmaLinux 9",
            shortName = "AlmaLinux 9",
            family = PackageManagerFamily.DNF,
            lxcDistro = "almalinux",
            lxcRelease = "9",
            approxDownloadMb = 76,
            recommended = false,
            badgeColorHex = "#0F766E"
        ),
        // Pacman & Zypper (2)
        DistroSpec(
            id = "archlinux",
            displayName = "Arch Linux ARM",
            shortName = "Arch ARM",
            family = PackageManagerFamily.PACMAN,
            lxcDistro = "archlinux",
            lxcRelease = "current",
            approxDownloadMb = 172,
            recommended = false,
            badgeColorHex = "#1793D1"
        ),
        DistroSpec(
            id = "opensuse",
            displayName = "openSUSE Tumbleweed",
            shortName = "openSUSE",
            family = PackageManagerFamily.ZYPPER,
            lxcDistro = "opensuse",
            lxcRelease = "tumbleweed",
            approxDownloadMb = 100,
            recommended = false,
            badgeColorHex = "#73BA25"
        )
    )

    private val byId = ALL.associateBy { it.id }

    fun find(id: String?): DistroSpec = byId[id] ?: byId.getValue(DEFAULT_DISTRO_ID)

    /**
     * Heuristic for initial mirror priority: China mainland locale/timezone tries
     * Tsinghua / Aliyun / npmmirror first; global users try official upstreams first.
     * Both directions automatically fall back to the other on connectivity failure.
     */
    fun isChinaPreferredRegion(): Boolean {
        val tz = TimeZone.getDefault().id
        if (tz in setOf("Asia/Shanghai", "Asia/Chongqing", "Asia/Harbin", "Asia/Urumqi")) {
            return true
        }
        val locale = Locale.getDefault()
        return locale.country.equals("CN", ignoreCase = true) ||
            (locale.language.equals("zh", ignoreCase = true) && locale.script.equals("Hans", ignoreCase = true))
    }

    fun mirrorRegionTag(): String = if (isChinaPreferredRegion()) "cn" else "global"

    fun lxcBaseUrls(): List<String> = if (isChinaPreferredRegion()) {
        listOf(TUNA_LXC_BASE, OFFICIAL_LXC_BASE)
    } else {
        listOf(OFFICIAL_LXC_BASE, TUNA_LXC_BASE)
    }

    fun nodeMirrorBases(): List<String> = if (isChinaPreferredRegion()) {
        listOf(NPMMIRROR_NODE_BASE, OFFICIAL_NODE_BASE)
    } else {
        listOf(OFFICIAL_NODE_BASE, NPMMIRROR_NODE_BASE)
    }

    fun nodeIndexUrls(): List<String> = nodeMirrorBases().map { "$it/index.json" }

    fun primaryNpmRegistry(): String = if (isChinaPreferredRegion()) {
        NPMMIRROR_REGISTRY
    } else {
        OFFICIAL_NPM_REGISTRY
    }
}
