package app.xingchen.toolbox.features

/**
 * Public, aggregate result of an offline data audit, not a claim that 780 sources were ported.
 * The original asset was read using strict JSON; scripts, headers, credentials and its full
 * third-party source directory are not distributed. Existing Xingchen source IDs are reused.
 */
internal data class VoyageBookSourceAuditGroup(
    val code: String,
    val label: String,
    val count: Int,
    val reason: String
)

internal data class VoyageBookSourceEntry(
    val id: String,
    /** Original root-array position, when this is a confirmed overlap with that asset. */
    val ordinal: Int?,
    val name: String,
    val baseUrl: String,
    val support: ContentSourceSupport,
    val reason: String,
    /** A real installed provider ID. No hostname-only placeholder is a source ID. */
    val sourceId: String?,
    val fromVoyage: Boolean
) {
    val canEnable: Boolean get() = support == ContentSourceSupport.SUPPORTED && sourceId != null
}

internal object VoyageBookSourceCatalog {
    const val AUDITED_SOURCE_COUNT = 780
    const val ORIGINAL_ASSET_BYTES = 3185492
    const val ORIGINAL_ASSET_SHA256 = "1529e6954e5cd7955b43940402d358373422425c8fbc15745ced9c4e5cbfd7aa"
    const val ORIGINAL_APK_SHA256 = "93e8d9776a7664bb02a6b6f85b5a9d4b47ef8154e550cdfda448606722667129"
    const val AUDIT_DATE = "2026-12-11"
    const val EVIDENCE = "原 APK assets/novel/sources.json 的严格 JSON 根数组；静态报告 assets-report.md 第126行同为780项"

    /**
     * Disjoint first-pass categories. Order: private marker, login configuration, critical script,
     * missing public origin, incomplete stages, declarative candidate. Candidate != adapted.
     */
    val auditGroups: List<VoyageBookSourceAuditGroup> = listOf(
        VoyageBookSourceAuditGroup("PRIVATE_FIELDS", "含鉴权或私有字段标记", 154,
            "规则字段名或值命中鉴权、Cookie、签名或设备标识标记；仅静态标记，未提取、公布或迁移任何值"),
        VoyageBookSourceAuditGroup("LOGIN_CONFIGURED", "含登录配置", 62,
            "配置包含登录页面、界面或登录检查；没有验证全部内容是否必须登录，未搬运登录会话"),
        VoyageBookSourceAuditGroup("SCRIPT_REQUIRED", "关键阶段含脚本", 267,
            "搜索、详情、目录或正文阶段包含 JavaScript / java 桥表达式；无脚本引擎不会执行这些规则"),
        VoyageBookSourceAuditGroup("NO_PUBLIC_BASE", "缺少可直接使用的公开来源地址", 28,
            "来源标识不能直接确认为无凭据的 HTTP/HTTPS 公开域名；没有把主机候选作为可用书源"),
        VoyageBookSourceAuditGroup("INCOMPLETE_RULES", "关键阶段缺失", 6,
            "搜索地址、搜索、详情、目录或正文规则至少缺少一项，尚不足以形成完整阅读流程"),
        VoyageBookSourceAuditGroup("DECLARATIVE_CANDIDATE", "无脚本声明式候选", 263,
            "初筛没有命中前述限制；仍可能使用 POST、特殊字符编码、扩展选择器、变量或正则，未计为已适配或在线可用")
    )

    /** Overlapping observations; these must never be added to the disjoint group counts. */
    const val ENTRIES_WITH_ANY_SCRIPT = 437
    const val ENTRIES_WITH_CRITICAL_SCRIPT = 410

    /**
     * Actual independently implemented providers. Four are supplementary Xingchen providers,
     * not claimed as recovered Voyage entries. All IDs predate this audit and remain stable.
     */
    val entries: List<VoyageBookSourceEntry> = listOf(
        VoyageBookSourceEntry("qq", 3, "QQ 阅读", "https://book.qq.com", ContentSourceSupport.SUPPORTED,
            "复用星辰既有公开网页适配与 qq 书架 ID；Voyage 第3项是另一套含 isVip 脚本的 API 规则，未执行或复制", "qq", true),
        VoyageBookSourceEntry("gutenberg", null, "古腾堡书库", "https://www.gutenberg.org", ContentSourceSupport.SUPPORTED,
            "星辰既有独立书源；整本公开 TXT；未在780项审计中找到同域来源，属于补充来源", "gutenberg", false),
        VoyageBookSourceEntry("wikisource", null, "中文维基文库", "https://zh.wikisource.org/w/api.php", ContentSourceSupport.SUPPORTED,
            "星辰既有 MediaWiki 页面适配；按具体卷回阅读，属于独立补充来源", "wikisource", false),
        VoyageBookSourceEntry("wikisource-en", null, "英文维基文库", "https://en.wikisource.org/w/api.php", ContentSourceSupport.SUPPORTED,
            "星辰既有 MediaWiki 页面适配；不是全书自动抓取，属于独立补充来源", "wikisource-en", false),
        VoyageBookSourceEntry("guwendao", null, "古文岛古籍索引", "https://www.guwendao.net", ContentSourceSupport.SUPPORTED,
            "星辰既有公开古籍索引；0.6.0已核对《老子》81章真实HTML，属于独立补充来源，不是全站搜索", "guwendao", false)
    )

    val reusedVoyageSourceCount: Int get() = entries.count { it.fromVoyage && it.canEnable }
    val supplementalSourceCount: Int get() = entries.count { !it.fromVoyage && it.canEnable }
    val adaptedSourceIds: Set<String> get() = entries.mapNotNull { it.sourceId }.toSet()
    val auditedSourceCount: Int get() = AUDITED_SOURCE_COUNT
    val candidateCount: Int get() = auditGroups.single { it.code == "DECLARATIVE_CANDIDATE" }.count
    val summary: String get() = "原始数据780项；声明式候选263项；现有同站独立适配${reusedVoyageSourceCount}项。候选尚未计为可用书源。"
    fun find(id: String): VoyageBookSourceEntry? = entries.firstOrNull { it.id == id }

    init {
        check(auditGroups.sumOf { it.count } == AUDITED_SOURCE_COUNT)
        check(auditGroups.map { it.code }.distinct().size == auditGroups.size)
        check(entries.map { it.id }.distinct().size == entries.size)
    }
}
