package top.xjunz.automator.app

import android.content.Context
import org.json.JSONArray
import top.xjunz.automator.engine.CustomRule
import top.xjunz.automator.engine.SkipConfig
import top.xjunz.automator.service.FallbackAccessibilityService

/**
 * Persistent configuration store using SharedPreferences, synced to both Shizuku and Accessibility backends.
 */
object ConfigStore {
    private const val PREF_NAME = "autoskip_v2_config"
    private const val KEY_CONFIG_JSON = "config_json"

    private val prefs by lazy {
        AutomatorApp.appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    @Volatile
    private var cached: SkipConfig? = null

    fun load(): SkipConfig {
        cached?.let { return it }
        val loaded = SkipConfig.fromJson(prefs.getString(KEY_CONFIG_JSON, null))
        cached = loaded
        return loaded
    }

    fun save(config: SkipConfig) {
        cached = config
        val json = config.toJson()
        prefs.edit().putString(KEY_CONFIG_JSON, json).apply()
        // Sync to both active backends
        AutomatorViewModel.get().pushConfigToRemote(json)
        FallbackAccessibilityService.updateConfig(config)
    }

    fun getAppMode(packageName: String): Int = load().getAppMode(packageName)

    fun setAppMode(packageName: String, mode: Int) {
        val current = load()
        val updatedModes = current.appModes.toMutableMap()
        if (mode == SkipConfig.MODE_DEFAULT) {
            updatedModes.remove(packageName)
        } else {
            updatedModes[packageName] = mode
        }
        save(current.copy(appModes = updatedModes))
    }

    fun addRule(rule: CustomRule) {
        val current = load()
        val list = current.customRules.toMutableList()
        list.removeAll { it.id == rule.id }
        list.add(0, rule)
        save(current.copy(customRules = list))
    }

    fun deleteRule(id: String) {
        val current = load()
        save(current.copy(customRules = current.customRules.filterNot { it.id == id }))
    }

    fun toggleRule(id: String, enabled: Boolean) {
        val current = load()
        val updated = current.customRules.map {
            if (it.id == id) it.copy(enabled = enabled) else it
        }
        save(current.copy(customRules = updated))
    }

    fun importRules(rawJson: String): Int {
        val imported = CustomRule.parseImportJson(rawJson)
        if (imported.isEmpty()) return 0
        val current = load()
        val merged = current.customRules.toMutableList()
        for (rule in imported) {
            val dup = merged.any {
                it.packageName == rule.packageName &&
                        it.activityName == rule.activityName &&
                        it.viewId == rule.viewId &&
                        it.text == rule.text &&
                        it.contentDesc == rule.contentDesc
            }
            if (!dup) merged.add(rule)
        }
        save(current.copy(customRules = merged))
        return imported.size
    }

    fun exportRulesJson(): String {
        val arr = JSONArray()
        load().customRules.forEach { arr.put(it.toJson()) }
        return arr.toString(2)
    }
}
