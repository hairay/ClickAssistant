package com.clickassistant.data

import android.content.Context
import com.clickassistant.model.ScriptConfig
import org.json.JSONObject

/**
 * 腳本儲存層 — 使用 SharedPreferences 存放多個腳本
 */
class ScriptRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /**
     * 儲存腳本
     */
    fun save(config: ScriptConfig): Boolean {
        return try {
            // apply() 為非同步寫碟：避免含 Base64 模板圖的大型腳本以 commit() 同步 I/O 阻塞主執行緒
            prefs.edit()
                .putString(keyOf(config.name), config.toJson().toString(2))
                .apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 載入指定名稱的腳本
     */
    fun load(name: String): ScriptConfig? {
        val jsonStr = prefs.getString(keyOf(name), null) ?: return null
        return try {
            ScriptConfig.fromJson(JSONObject(jsonStr))
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 刪除腳本
     */
    fun delete(name: String) {
        prefs.edit().remove(keyOf(name)).apply()
    }

    /**
     * 列出所有腳本名稱
     */
    fun listNames(): List<String> {
        return prefs.all.keys
            .filter { it.startsWith(KEY_PREFIX) }
            .map { it.removePrefix(KEY_PREFIX) }
            .sorted()
    }

    /**
     * 列出所有腳本
     */
    fun listAll(): List<ScriptConfig> {
        return listNames().mapNotNull { load(it) }
    }

    private fun keyOf(name: String) = "$KEY_PREFIX$name"

    companion object {
        private const val PREF_NAME = "click_assistant_scripts"
        private const val KEY_PREFIX = "script_"
    }
}
