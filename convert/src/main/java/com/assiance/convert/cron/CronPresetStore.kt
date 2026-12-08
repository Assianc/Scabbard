package com.assiance.convert.cron

import android.content.Context
import org.json.JSONArray

/**
 * 「晨昏」保存的 cron 表达式收藏。
 *
 * 这些表达式同时要给「冬去鸟鸣时」的定时提醒读取。两个辅助模块平级、互相看不到
 * 对方的符号，也不能新增共享模块，所以这里用**字面量约定**同一份存储：
 * 文件名 `cron_presets`、key `cron_preset_list`、值为 JSON 字符串数组。
 * alm 侧有一份同样的实现（`com.assiance.alm.CronPresetStore`），两边的这三个
 * 字面量必须保持一致，改一处就要同步另一处。
 */
object CronPresetStore {

    private const val PREFS_NAME = "cron_presets"
    private const val LIST_KEY = "cron_preset_list"

    /** 列表最多保留的条数，避免 SharedPreferences 无限增长。 */
    private const val MAX_ITEMS = 50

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

    /**
     * 把表达式加到列表最前面。
     *
     * @return true 表示新增成功；false 表示已存在（或表达式为空）
     */
    fun save(context: Context, expression: String): Boolean {
        val value = expression.trim()
        if (value.isBlank()) return false

        val current = load(context)
        if (value in current) return false

        val updated = (listOf(value) + current).take(MAX_ITEMS)
        val array = JSONArray()
        updated.forEach { array.put(it) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(LIST_KEY, array.toString())
            .apply()
        return true
    }
}
