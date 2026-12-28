package top.xjunz.automator.engine

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Unified configuration shared by Shizuku UiAutomation service and AccessibilityService fallback.
 */
data class CustomRule(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val packageName: String,
    val activityName: String? = null,
    val viewId: String? = null,
    val text: String? = null,
    val contentDesc: String? = null,
    val actionType: Int = ACTION_AUTO,
    val enabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("packageName", packageName)
        if (!activityName.isNullOrBlank()) put("activityName", activityName)
        if (!viewId.isNullOrBlank()) put("viewId", viewId)
        if (!text.isNullOrBlank()) put("text", text)
        if (!contentDesc.isNullOrBlank()) put("contentDesc", contentDesc)
        put("actionType", actionType)
        put("enabled", enabled)
    }

    companion object {
        const val ACTION_AUTO = 0
        const val ACTION_CLICK_ONLY = 1
        const val ACTION_COORDINATE_ONLY = 2

        fun fromJson(obj: JSONObject): CustomRule? {
            val pkg = obj.optString("packageName", "").trim()
            if (pkg.isEmpty()) return null
            return CustomRule(
                id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString().take(8) },
                name = obj.optString("name", pkg),
                packageName = pkg,
                activityName = obj.optString("activityName", "").ifBlank { null },
                viewId = obj.optString("viewId", "").ifBlank { null },
                text = obj.optString("text", "").ifBlank { null },
                contentDesc = obj.optString("contentDesc", "").ifBlank { null },
                actionType = obj.optInt("actionType", ACTION_AUTO),
                enabled = obj.optBoolean("enabled", true)
            )
        }

        /**
         * Parse either native CustomRule JSON array/object or a GKD-compatible subscription subset.
         */
        fun parseImportJson(raw: String): List<CustomRule> {
            val trimmed = raw.trim()
            val result = mutableListOf<CustomRule>()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (item.has("packageName")) {
                        fromJson(item)?.let { result.add(it) }
                    } else if (item.has("id") && item.has("groups")) {
                        result.addAll(parseGkdApp(item))
                    }
                }
            } else if (trimmed.startsWith("{")) {
                val obj = JSONObject(trimmed)
                when {
                    obj.has("rules") && obj.optJSONArray("rules") != null -> {
                        val arr = obj.getJSONArray("rules")
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { fromJson(it)?.let(result::add) }
                        }
                    }
                    obj.has("apps") && obj.optJSONArray("apps") != null -> {
                        val apps = obj.getJSONArray("apps")
                        for (i in 0 until apps.length()) {
                            apps.optJSONObject(i)?.let { result.addAll(parseGkdApp(it)) }
                        }
                    }
                    obj.has("id") && obj.has("groups") -> {
                        result.addAll(parseGkdApp(obj))
                    }
                    obj.has("packageName") -> {
                        fromJson(obj)?.let { result.add(it) }
                    }
                }
            }
            return result
        }

        private fun parseGkdApp(appObj: JSONObject): List<CustomRule> {
            val pkg = appObj.optString("id", "").trim()
            if (pkg.isEmpty()) return emptyList()
            val appName = appObj.optString("name", pkg)
            val groups = appObj.optJSONArray("groups") ?: return emptyList()
            val out = mutableListOf<CustomRule>()
            val textRegex = Regex("""text\s*[\^*]?=\s*["']([^"']+)["']""")
            val descRegex = Regex("""desc\s*[\^*]?=\s*["']([^"']+)["']""")
            val idRegex = Regex("""(?:vid|id)\s*[\^*]?=\s*["']([^"']+)["']""")

            for (g in 0 until groups.length()) {
                val group = groups.optJSONObject(g) ?: continue
                val groupName = group.optString("name", "规则 ${g + 1}")
                val groupActivities = group.optJSONArray("activityIds")
                val defaultActivity = if (groupActivities != null && groupActivities.length() > 0) {
                    groupActivities.optString(0, "").ifBlank { null }
                } else null

                val rulesAny = group.opt("rules")
                val rulesList = mutableListOf<JSONObject>()
                when (rulesAny) {
                    is JSONArray -> {
                        for (r in 0 until rulesAny.length()) {
                            when (val elem = rulesAny.opt(r)) {
                                is JSONObject -> rulesList.add(elem)
                                is String -> rulesList.add(JSONObject().put("matches", elem))
                            }
                        }
                    }
                    is JSONObject -> rulesList.add(rulesAny)
                    is String -> rulesList.add(JSONObject().put("matches", rulesAny))
                }

                for ((idx, ruleObj) in rulesList.withIndex()) {
                    val matchesAny = ruleObj.opt("matches")
                    val selector = when (matchesAny) {
                        is String -> matchesAny
                        is JSONArray -> matchesAny.optString(0, "")
                        else -> ""
                    }
                    if (selector.isBlank()) continue
                    val textVal = textRegex.find(selector)?.groupValues?.getOrNull(1)
                    val descVal = descRegex.find(selector)?.groupValues?.getOrNull(1)
                    val idVal = idRegex.find(selector)?.groupValues?.getOrNull(1)
                    if (textVal == null && descVal == null && idVal == null) continue

                    val ruleActs = ruleObj.optJSONArray("activityIds")
                    val act = if (ruleActs != null && ruleActs.length() > 0) {
                        ruleActs.optString(0, "").ifBlank { defaultActivity }
                    } else defaultActivity

                    out.add(
                        CustomRule(
                            name = "$appName - $groupName" + if (rulesList.size > 1) " #${idx + 1}" else "",
                            packageName = pkg,
                            activityName = act,
                            viewId = idVal,
                            text = textVal,
                            contentDesc = descVal,
                            actionType = CustomRule.ACTION_AUTO,
                            enabled = group.optBoolean("enable", true)
                        )
                    )
                }
            }
            return out
        }
    }
}

data class SkipConfig(
    val keywords: List<String> = DEFAULT_KEYWORDS,
    val regexPatterns: List<String> = DEFAULT_REGEX,
    val matchContentDesc: Boolean = true,
    val launchWindowSeconds: Int = 8,
    val appModes: Map<String, Int> = emptyMap(),
    val customRules: List<CustomRule> = emptyList(),
    val clickFallbackDelayMs: Long = 180L
) {
    fun getAppMode(packageName: String): Int = appModes[packageName] ?: MODE_DEFAULT

    fun toJson(): String = JSONObject().apply {
        put("keywords", JSONArray(keywords))
        put("regexPatterns", JSONArray(regexPatterns))
        put("matchContentDesc", matchContentDesc)
        put("launchWindowSeconds", launchWindowSeconds)
        put("clickFallbackDelayMs", clickFallbackDelayMs)
        val modesObj = JSONObject()
        appModes.forEach { (k, v) -> modesObj.put(k, v) }
        put("appModes", modesObj)
        val rulesArr = JSONArray()
        customRules.forEach { rulesArr.put(it.toJson()) }
        put("customRules", rulesArr)
    }.toString()

    companion object {
        const val MODE_DEFAULT = 0
        const val MODE_WHITELIST_DISABLE = 1
        const val MODE_ALWAYS_ACTIVE = 2

        val DEFAULT_KEYWORDS = listOf("跳过", "skip", "跳过广告", "关闭广告")
        val DEFAULT_REGEX = listOf(
            "^\\d+\\s*[sS秒]?\\s*跳过$",
            "^跳过\\s*\\d+\\s*[sS秒]?$",
            "^\\d+\\s*[sS秒]\\s*关闭$"
        )

        fun fromJson(raw: String?): SkipConfig {
            if (raw.isNullOrBlank()) return SkipConfig()
            return try {
                val obj = JSONObject(raw)
                val kwArr = obj.optJSONArray("keywords")
                val keywords = if (kwArr != null) {
                    (0 until kwArr.length()).mapNotNull { kwArr.optString(it).trim().ifBlank { null } }
                } else DEFAULT_KEYWORDS

                val rxArr = obj.optJSONArray("regexPatterns")
                val regexes = if (rxArr != null) {
                    (0 until rxArr.length()).mapNotNull { rxArr.optString(it).trim().ifBlank { null } }
                } else DEFAULT_REGEX

                val modesMap = mutableMapOf<String, Int>()
                obj.optJSONObject("appModes")?.let { mObj ->
                    val keys = mObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        modesMap[k] = mObj.optInt(k, MODE_DEFAULT)
                    }
                }

                val rules = mutableListOf<CustomRule>()
                obj.optJSONArray("customRules")?.let { rArr ->
                    for (i in 0 until rArr.length()) {
                        rArr.optJSONObject(i)?.let { CustomRule.fromJson(it)?.let(rules::add) }
                    }
                }

                SkipConfig(
                    keywords = keywords.ifEmpty { DEFAULT_KEYWORDS },
                    regexPatterns = regexes,
                    matchContentDesc = obj.optBoolean("matchContentDesc", true),
                    launchWindowSeconds = obj.optInt("launchWindowSeconds", 8),
                    appModes = modesMap,
                    customRules = rules,
                    clickFallbackDelayMs = obj.optLong("clickFallbackDelayMs", 180L)
                )
            } catch (_: Throwable) {
                SkipConfig()
            }
        }
    }
}
