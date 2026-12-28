package top.xjunz.automator.engine

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import top.xjunz.automator.model.Result
import top.xjunz.automator.util.formatCurrentTime
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared ad-skipping engine used by both Shizuku UiAutomation and AccessibilityService fallback.
 */
class SkipEngine(
    private val hostPackageName: String = "top.xjunz.automator",
    private val launcherPackageProvider: () -> String? = { null },
    private val screenBoundsProvider: () -> Rect = { Rect(0, 0, 1080, 2400) },
    private val onLog: (String) -> Unit = {}
) {

    interface ClickInjector {
        fun injectClick(rect: Rect)
        fun postDelayed(delayMs: Long, runnable: Runnable)
    }

    data class DiagnosticEntry(
        val timestamp: String,
        val packageName: String,
        val activityName: String?,
        val text: String?,
        val passed: Boolean,
        val reason: String,
        val ruleName: String? = null
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("timestamp", timestamp)
            put("packageName", packageName)
            put("activityName", activityName ?: "")
            put("text", text ?: "")
            put("passed", passed)
            put("reason", reason)
            put("ruleName", ruleName ?: "")
        }
    }

    @Volatile
    var config: SkipConfig = SkipConfig()
        private set

    @Volatile
    private var compiledRegexes: List<Regex> = compileRegexes(config.regexPatterns)

    @Volatile
    private var rulesByPackage: Map<String, List<CustomRule>> = emptyMap()

    @Volatile
    private var currentPackage: String? = null

    @Volatile
    private var currentActivity: String? = null

    @Volatile
    private var windowStartTimeMs: Long = 0L

    private val lastSkipTimeByPkg = ConcurrentHashMap<String, Long>()
    private val diagnostics = ArrayDeque<DiagnosticEntry>(MAX_DIAGNOSTICS)

    fun updateConfig(newConfig: SkipConfig) {
        config = newConfig
        compiledRegexes = compileRegexes(newConfig.regexPatterns)
        rulesByPackage = newConfig.customRules.filter { it.enabled }.groupBy { it.packageName }
        onLog("Config updated: keywords=${newConfig.keywords.size}, regex=${compiledRegexes.size}, " +
                "window=${newConfig.launchWindowSeconds}s, modes=${newConfig.appModes.size}, rules=${newConfig.customRules.size}")
    }

    fun notifyScreenOn() {
        windowStartTimeMs = System.currentTimeMillis()
    }

    fun getDiagnosticsJson(): String {
        val arr = JSONArray()
        synchronized(diagnostics) {
            diagnostics.forEach { arr.put(it.toJson()) }
        }
        return arr.toString()
    }

    private fun recordDiagnostic(entry: DiagnosticEntry) {
        synchronized(diagnostics) {
            if (diagnostics.size >= MAX_DIAGNOSTICS) {
                diagnostics.removeFirst()
            }
            diagnostics.addLast(entry)
        }
    }

    private fun compileRegexes(patterns: List<String>): List<Regex> {
        return patterns.mapNotNull { p ->
            runCatching { Regex(p, RegexOption.IGNORE_CASE) }.getOrNull()
        }
    }

    fun isPackageIgnored(packageName: String): Boolean {
        if (packageName == hostPackageName) return true
        if (packageName == "android") return true
        if (packageName.startsWith("com.android.")) return true
        if (packageName == launcherPackageProvider()) return true
        return false
    }

    /**
     * Process an incoming AccessibilityEvent.
     * Returns true if a new skip was triggered and should be counted in statistics.
     */
    fun processEvent(
        event: AccessibilityEvent,
        rootNodeProvider: () -> AccessibilityNodeInfo?,
        result: Result,
        injector: ClickInjector
    ): Boolean {
        val packageName = event.packageName?.toString() ?: return false
        val now = System.currentTimeMillis()

        // Track foreground package & activity transitions
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val cls = event.className?.toString()
            if (!cls.isNullOrBlank() && !cls.startsWith("android.widget.") && !cls.startsWith("android.view.")) {
                currentActivity = cls
            }
        }
        if (currentPackage != packageName) {
            currentPackage = packageName
            windowStartTimeMs = now
        }

        if (isPackageIgnored(packageName)) return false

        val cfg = config
        val mode = cfg.getAppMode(packageName)
        if (mode == SkipConfig.MODE_WHITELIST_DISABLE) {
            return false
        }
        if (mode == SkipConfig.MODE_DEFAULT && cfg.launchWindowSeconds > 0) {
            if (now - windowStartTimeMs > cfg.launchWindowSeconds * 1000L) {
                return false
            }
        }

        // Cooldown guard per package to avoid double-triggering the same splash ad
        val lastSkip = lastSkipTimeByPkg[packageName] ?: 0L
        if (now - lastSkip < SKIP_COOLDOWN_MS) {
            return false
        }

        val source = event.source ?: rootNodeProvider() ?: return false
        result.reset()
        result.pkgName = packageName

        // 1. Try precision Custom Rules first
        val pkgRules = rulesByPackage[packageName]
        if (!pkgRules.isNullOrEmpty()) {
            for (rule in pkgRules) {
                if (!matchesActivity(rule.activityName, currentActivity)) continue
                val target = findNodeForRule(source, rule)
                    ?: rootNodeProvider()?.let { if (it !== source) findNodeForRule(it, rule) else null }
                if (target != null && target.isVisibleToUser) {
                    val rect = Rect().also { target.getBoundsInScreen(it) }
                    if (!rect.isEmpty) {
                        result.passed = true
                        result.bounds = rect
                        result.text = target.text?.toString() ?: target.contentDescription?.toString() ?: rule.name
                        result.portrait = getWindowRect(target).let { it.width() < it.height() }
                        performSafeClick(target, rect, getWindowRect(target), rule.actionType, result, injector)
                        lastSkipTimeByPkg[packageName] = now
                        recordDiagnostic(
                            DiagnosticEntry(
                                timestamp = formatCurrentTime(),
                                packageName = packageName,
                                activityName = currentActivity,
                                text = result.text,
                                passed = true,
                                reason = "rule matched",
                                ruleName = rule.name
                            )
                        )
                        return true
                    }
                }
            }
        }

        // 2. Heuristic engine (keywords + regex + contentDescription)
        checkSource(source, result, inject = true, injector = injector)
        if (result.passed) {
            lastSkipTimeByPkg[packageName] = now
            recordDiagnostic(
                DiagnosticEntry(
                    timestamp = formatCurrentTime(),
                    packageName = packageName,
                    activityName = currentActivity,
                    text = result.text,
                    passed = true,
                    reason = if (result.getInjectionType() == Result.INJECTION_ACTION) "action click" else "coordinate click"
                )
            )
            return true
        } else if (result.getReason() != Result.REASON_ILLEGAL_TARGET && result.getReason() != Result.REASON_NONE) {
            recordDiagnostic(
                DiagnosticEntry(
                    timestamp = formatCurrentTime(),
                    packageName = packageName,
                    activityName = currentActivity,
                    text = result.text,
                    passed = false,
                    reason = result.reasonSummary()
                )
            )
        }
        return false
    }

    /**
     * Standalone check used by TestActivity (no click injection).
     */
    fun standaloneCheck(root: AccessibilityNodeInfo?, result: Result) {
        result.reset()
        if (root == null) {
            result.maskReason(Result.REASON_NONE)
            return
        }
        val candidates = collectCandidateNodes(root)
        if (candidates.isEmpty()) {
            result.maskReason(Result.REASON_NONE)
            return
        }
        for (node in candidates) {
            if (node.isEditable) continue
            result.reset()
            result.pkgName = root.packageName?.toString()
            checkNode(node, result, inject = false, injector = null)
            if (result.passed) return
        }
    }

    private fun matchesActivity(ruleActivity: String?, currentAct: String?): Boolean {
        if (ruleActivity.isNullOrBlank()) return true
        if (currentAct.isNullOrBlank()) return false
        return currentAct == ruleActivity || currentAct.endsWith(ruleActivity)
    }

    private fun findNodeForRule(root: AccessibilityNodeInfo, rule: CustomRule): AccessibilityNodeInfo? {
        if (!rule.viewId.isNullOrBlank()) {
            val fullId = if (rule.viewId.contains(":id/")) rule.viewId else "${rule.packageName}:id/${rule.viewId}"
            val byId = runCatching { root.findAccessibilityNodeInfosByViewId(fullId) }.getOrNull()
            if (!byId.isNullOrEmpty()) {
                val match = byId.firstOrNull { node ->
                    node.isVisibleToUser && matchesTextAndDesc(node, rule.text, rule.contentDesc)
                }
                if (match != null) return match
            }
        }
        if (!rule.text.isNullOrBlank() && !rule.text.startsWith("regex:")) {
            val byText = runCatching { root.findAccessibilityNodeInfosByText(rule.text) }.getOrNull()
            if (!byText.isNullOrEmpty()) {
                val match = byText.firstOrNull { node ->
                    node.isVisibleToUser && matchesTextAndDesc(node, rule.text, rule.contentDesc) &&
                            (rule.viewId.isNullOrBlank() || (node.viewIdResourceName?.endsWith(rule.viewId) == true))
                }
                if (match != null) return match
            }
        }
        // Bounded DFS fallback for contentDesc or regex text
        return findNodeDfs(root, 0, intArrayOf(0)) { node ->
            node.isVisibleToUser &&
                    (rule.viewId.isNullOrBlank() || (node.viewIdResourceName?.endsWith(rule.viewId) == true)) &&
                    matchesTextAndDesc(node, rule.text, rule.contentDesc)
        }
    }

    private fun matchesTextAndDesc(node: AccessibilityNodeInfo, textRule: String?, descRule: String?): Boolean {
        if (!textRule.isNullOrBlank()) {
            val nodeText = node.text?.toString()?.trim() ?: return false
            if (textRule.startsWith("regex:")) {
                val rx = runCatching { Regex(textRule.removePrefix("regex:"), RegexOption.IGNORE_CASE) }.getOrNull()
                    ?: return false
                if (!rx.containsMatchIn(nodeText)) return false
            } else if (!nodeText.contains(textRule, ignoreCase = true)) {
                return false
            }
        }
        if (!descRule.isNullOrBlank()) {
            val nodeDesc = node.contentDescription?.toString()?.trim() ?: return false
            if (descRule.startsWith("regex:")) {
                val rx = runCatching { Regex(descRule.removePrefix("regex:"), RegexOption.IGNORE_CASE) }.getOrNull()
                    ?: return false
                if (!rx.containsMatchIn(nodeDesc)) return false
            } else if (!nodeDesc.contains(descRule, ignoreCase = true)) {
                return false
            }
        }
        return true
    }

    private fun findNodeDfs(
        node: AccessibilityNodeInfo,
        depth: Int,
        visited: IntArray,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (depth > MAX_DFS_DEPTH || visited[0] >= MAX_DFS_NODES) return null
        visited[0]++
        if (predicate(node)) return node
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            val found = findNodeDfs(child, depth + 1, visited, predicate)
            if (found != null) return found
        }
        return null
    }

    private fun collectCandidateNodes(source: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val cfg = config
        val seen = LinkedHashMap<Int, AccessibilityNodeInfo>()
        for (kw in cfg.keywords) {
            val found = runCatching { source.findAccessibilityNodeInfosByText(kw) }.getOrNull() ?: continue
            for (n in found) {
                seen.putIfAbsent(n.hashCode(), n)
            }
        }
        // If no text keyword matched, scan bounded tree for contentDescription or regex matches
        if (seen.isEmpty() && (cfg.matchContentDesc || compiledRegexes.isNotEmpty())) {
            val visited = intArrayOf(0)
            collectByDescOrRegex(source, 0, visited, seen)
        }
        return seen.values.toList()
    }

    private fun collectByDescOrRegex(
        node: AccessibilityNodeInfo,
        depth: Int,
        visited: IntArray,
        out: MutableMap<Int, AccessibilityNodeInfo>
    ) {
        if (depth > MAX_DFS_DEPTH || visited[0] >= MAX_DFS_NODES) return
        visited[0]++
        val text = node.text?.toString()?.trim()
        val desc = if (config.matchContentDesc) node.contentDescription?.toString()?.trim() else null
        if (matchesKeywordOrRegex(text) || matchesKeywordOrRegex(desc)) {
            out.putIfAbsent(node.hashCode(), node)
        }
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            collectByDescOrRegex(child, depth + 1, visited, out)
        }
    }

    private fun matchesKeywordOrRegex(value: String?): Boolean {
        if (value.isNullOrBlank() || value.length > 14) return false
        for (kw in config.keywords) {
            if (value.contains(kw, ignoreCase = true)) return true
        }
        for (rx in compiledRegexes) {
            if (rx.matches(value)) return true
        }
        return false
    }

    fun checkSource(
        source: AccessibilityNodeInfo,
        result: Result,
        inject: Boolean,
        injector: ClickInjector?
    ) {
        result.pkgName = source.packageName?.toString()
        val candidates = collectCandidateNodes(source)
        when (candidates.size) {
            0 -> result.maskReason(Result.REASON_ILLEGAL_TARGET or Result.REASON_MASK_PORTRAIT)
            1 -> checkNode(candidates.first(), result, inject, injector)
            else -> {
                // Filter out invisible/editable duplicates before rejecting as ambiguous
                val valid = candidates.filter { it.isVisibleToUser && !it.isEditable }
                if (valid.size == 1) {
                    checkNode(valid.first(), result, inject, injector)
                } else {
                    result.maskReason(Result.REASON_ILLEGAL_TARGET or Result.REASON_MASK_TRANSVERSE)
                }
            }
        }
    }

    private fun getWindowRect(node: AccessibilityNodeInfo): Rect {
        val rect = Rect()
        runCatching { node.window?.getBoundsInScreen(rect) }
        if (rect.isEmpty) {
            rect.set(screenBoundsProvider())
        }
        return rect
    }

    private fun checkNode(
        node: AccessibilityNodeInfo,
        result: Result,
        inject: Boolean,
        injector: ClickInjector?
    ) {
        result.nodeHash = node.hashCode()
        if (!node.isVisibleToUser) {
            result.maskReason(Result.REASON_INVISIBLE)
            return
        }
        if (node.isEditable) {
            result.maskReason(Result.REASON_EDITABLE)
            return
        }
        val candidateLabel = node.text?.takeIf { it.isNotBlank() }
            ?: if (config.matchContentDesc) node.contentDescription?.takeIf { it.isNotBlank() } else null
        if (candidateLabel == null || !checkText(candidateLabel, result)) return

        val nodeRect = Rect().also { node.getBoundsInScreen(it) }
        result.bounds = nodeRect
        val windowRect = getWindowRect(node)
        if (!checkRegion(nodeRect, windowRect, result)) return
        if (!checkSize(nodeRect, windowRect, result)) return

        result.passed = true
        if (inject && injector != null) {
            performSafeClick(node, nodeRect, windowRect, CustomRule.ACTION_AUTO, result, injector)
        }
    }

    private fun performSafeClick(
        node: AccessibilityNodeInfo,
        nodeRect: Rect,
        windowRect: Rect,
        actionType: Int,
        result: Result,
        injector: ClickInjector
    ) {
        if (actionType == CustomRule.ACTION_COORDINATE_ONLY) {
            result.maskReason(Result.REASON_MASK_NOT_CLICKABLE or Result.REASON_MASK_PARENT)
            injector.injectClick(nodeRect)
            return
        }

        val clickTarget: AccessibilityNodeInfo? = when {
            node.isClickable -> node
            else -> {
                result.maskReason(Result.REASON_MASK_NOT_CLICKABLE)
                val parent = node.parent
                if (parent != null && parent.isClickable) {
                    val parentBounds = Rect().also { parent.getBoundsInScreen(it) }
                    result.parentBounds = parentBounds
                    val nodeArea = (nodeRect.width().toLong() * nodeRect.height().toLong()).coerceAtLeast(1L)
                    val parentArea = parentBounds.width().toLong() * parentBounds.height().toLong()
                    // Guard: never click a giant parent ad container!
                    if (parentArea <= nodeArea * 6L && checkSize(parentBounds, windowRect, Result())) {
                        result.bounds = parentBounds
                        parent
                    } else null
                } else null
            }
        }

        if (clickTarget != null) {
            val acted = runCatching { clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (actionType == CustomRule.ACTION_CLICK_ONLY) return
            // Verify node disappearance before falling back to coordinate injection (avoids click-through!)
            val delay = config.clickFallbackDelayMs.coerceIn(80L, 500L)
            if (!acted) {
                result.maskReason(Result.REASON_MASK_PARENT)
                injector.injectClick(nodeRect)
            } else {
                injector.postDelayed(delay) {
                    val stillThere = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
                            node.refresh() && node.isVisibleToUser
                        } else false
                    }.getOrDefault(false)
                    if (stillThere) {
                        val currentRect = Rect().also { node.getBoundsInScreen(it) }
                        if (!currentRect.isEmpty && currentRect == nodeRect) {
                            injector.injectClick(currentRect)
                        }
                    }
                }
            }
        } else {
            result.maskReason(Result.REASON_MASK_PARENT)
            injector.injectClick(nodeRect)
        }
    }

    private fun checkText(text: CharSequence, result: Result): Boolean {
        val trimmed = text.trim().toString()
        result.text = trimmed
        // Allow regex matches directly if short enough
        if (trimmed.length <= 12 && compiledRegexes.any { it.matches(trimmed) }) {
            return true
        }
        if (trimmed.length > 10) {
            result.maskReason(Result.REASON_ILLEGAL_TEXT or Result.REASON_MASK_TRANSVERSE)
            return false
        }
        if (trimmed.count { it > '~' } > 4) {
            result.maskReason(Result.REASON_ILLEGAL_TEXT or Result.REASON_MASK_PORTRAIT)
            return false
        }
        return true
    }

    private fun checkRegion(nodeRect: Rect, windowRect: Rect, result: Result): Boolean {
        if (nodeRect.exactCenterX() < windowRect.width() / 3f * 2) {
            result.maskReason(Result.REASON_ILLEGAL_LOCATION or Result.REASON_MASK_TRANSVERSE)
            return false
        }
        return true
    }

    private fun checkSize(nodeRect: Rect, windowRect: Rect, result: Result): Boolean {
        val nw = nodeRect.width().coerceAtLeast(nodeRect.height())
        val nh = nodeRect.width().coerceAtMost(nodeRect.height())
        val isPortrait = windowRect.width() < windowRect.height()
        result.portrait = isPortrait
        if (isPortrait) {
            if (nw == 0 || nw >= windowRect.width() / 3) {
                result.maskReason(Result.REASON_ILLEGAL_SIZE or Result.REASON_MASK_TRANSVERSE)
                return false
            }
            if (nh == 0 || nh >= windowRect.height() / 8) {
                result.maskReason(Result.REASON_ILLEGAL_SIZE or Result.REASON_MASK_PORTRAIT)
                return false
            }
        } else {
            if (nw == 0 || nw > windowRect.width() / 6) {
                result.maskReason(Result.REASON_ILLEGAL_SIZE or Result.REASON_MASK_TRANSVERSE)
                return false
            }
            if (nh == 0 || nh > windowRect.height() / 4) {
                result.maskReason(Result.REASON_ILLEGAL_SIZE or Result.REASON_MASK_PORTRAIT)
                return false
            }
        }
        return true
    }

    companion object {
        private const val MAX_DIAGNOSTICS = 30
        private const val MAX_DFS_DEPTH = 12
        private const val MAX_DFS_NODES = 120
        private const val SKIP_COOLDOWN_MS = 1500L
    }
}
