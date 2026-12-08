package com.assiance.alm

import android.content.Context
import org.json.JSONArray

/**
 * 读取「晨昏」保存的 cron 表达式收藏。
 *
 * 与 `com.assiance.convert.cron.CronPresetStore` 是同一份契约的两份声明：
 * 文件名 `cron_presets`、key `cron_preset_list`、值为 JSON 字符串数组。
 * 两个辅助模块互相看不到符号，这三个字面量必须与 convert 侧保持一致。
 */
object CronPresetStore {

    private const val PREFS_NAME = "cron_presets"
    private const val LIST_KEY = "cron_preset_list"

    fun load(context: Context): List<String> {
        val json = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(LIST_KEY, "[]") ?: "[]"
        return try {
            val array = JSONArray(json)
            (0 until array.length())
                .mapNotNull { array.optString(it, "").takeIf { value -> value.isNotBlank() } }
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }
}
