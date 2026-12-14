package com.baigao.countdown

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * v1.0.0.77：吃药记录的云端备份 / 恢复 / 删除（免令牌，可存多份备份）。
 *
 * 云端文件是固定的 JSON 存储 bin，备份与恢复**都不需要令牌、不需要填任何东西**：
 * - 备份：PUT 整个 backups 数组（固定 bin 自带的写入密钥只编译在 App 里，用户看不到也不用填）；
 * - 恢复：匿名 GET 同一份文件，重装 / 换机点「恢复记录」就能列出并选一份恢复；
 * - 兼容：旧版单份格式（v=1，taken/makeup/takenAt 直接在根上）会被当成一份老备份读出来。
 *
 * 记录变动不再自动覆盖云端；只有点「备份记录」并确认后才会在云端新建一份备份。
 */
object MedicineCloudSync {

    /** 同步结果：ok=false 时 message 是可直接弹给用户看的中文原因。 */
    data class Result(val ok: Boolean, val message: String)

    /** 云端某一备份的摘要，给确认弹窗逐条列出。 */
    data class BackupSummary(
        val id: String,
        val time: Long,
        val normal: Int,
        val makeup: Int
    ) {
        val timeText: String
            get() = SimpleDateFormat("yyyy年MM月dd日 HH:mm:ss", Locale.getDefault())
                .format(Date(time))
    }

    /** 列出云端备份的结果：backups 为空 = 云端还没有备份。 */
    data class ListResult(
        val ok: Boolean,
        val message: String,
        val backups: List<BackupSummary> = emptyList()
    )

    /** 导出平台通用 JSON 的结果：text 是可直接复制 / 发给其它平台解析的 JSON。 */
    data class TextResult(val ok: Boolean, val message: String, val text: String = "")

    /** 内部用：一份备份的完整 JSON。 */
    private data class Entry(val id: String, val time: Long, val json: JSONObject) {
        fun summary(): BackupSummary {
            val taken = json.optJSONArray("taken")?.length() ?: 0
            val makeup = json.optJSONArray("makeup")?.length() ?: 0
            return BackupSummary(id, time, if (taken > makeup) taken - makeup else 0, makeup)
        }
    }

    private const val PREF = "medicine_cloud_sync"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val KEY_LAST_TOUCH = "last_touch"
    /** 免费 bin 30 天不写会回收；App 每 7 天静默回写一次，保住已有备份。 */
    private const val TOUCH_INTERVAL = 7L * 24 * 60 * 60 * 1000L
    /** 免令牌云端固定 bin：读公开，写用随 App 分发的 bin key（不是 GitHub 令牌）。 */
    private const val BIN_ID = "EcYvb8cfnMP6ig"
    private const val BIN_KEY = "ELWaAUd4c65YviZmE58zJ_rY2RvOm2wY"
    private const val BASE_URL = "https://jsonstorage.com"
    /** v1.0.0.119：平台通用备份格式标识 —— 浏览器 / 其它 App 按这个结构读写即可。 */
    private const val PORTABLE_FORMAT = "countdown-medicine"
    private const val PORTABLE_SCHEMA = 1
    /** 跨设备备份码前缀：CDM1|云端 bin|备份 id，换机 / 换平台粘贴即可定位同一份备份。 */
    private const val CODE_PREFIX = "CDM1|"

    /** 单线程串行访问云端文件，避免并发写同一份文件丢备份。 */
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "medicine-cloud-sync").apply { isDaemon = true }
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 保留旧接口，界面上不再需要令牌；始终视为已配置。 */
    fun isConfigured(ctx: Context): Boolean = true

    /** 上次成功备份的时间文案（只显示到分钟）。 */
    fun lastSyncText(ctx: Context): String {
        val t = prefs(ctx).getLong(KEY_LAST_SYNC, 0L)
        if (t <= 0L) return "还没备份过"
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(t))
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY_LAST_SYNC).apply()
    }

    // ---------------- 记录 <-> JSON ----------------

    /** 把本机三份吃药记录打成一份完整快照；taken / makeup 排序后写入，便于肉眼核对。 */
    private fun newSnapshot(ctx: Context, id: String, time: Long): JSONObject {
        val taken = MedicineReminder.takenKeys(ctx)
        val makeup = MedicineReminder.makeupKeys(ctx)
        val at = JSONObject()
        for (k in taken) {
            val millis = MedicineReminder.takenTimeMillis(ctx, k)
            if (millis > 0L) at.put(k, millis)
        }
        return JSONObject()
            .put("id", id)
            .put("time", time)
            .put("taken", JSONArray(taken.sorted()))
            .put("makeup", JSONArray(makeup.sorted()))
            .put("takenAt", at)
    }

    private fun applySnapshot(ctx: Context, json: JSONObject) {
        val takenArr = json.optJSONArray("taken") ?: JSONArray()
        val taken = LinkedHashSet<String>()
        for (i in 0 until takenArr.length()) {
            val s = takenArr.optString(i, "")
            if (s.isNotBlank()) taken.add(s)
        }
        val makeupArr = json.optJSONArray("makeup") ?: JSONArray()
        val makeup = LinkedHashSet<String>()
        for (i in 0 until makeupArr.length()) {
            val s = makeupArr.optString(i, "")
            if (s.isNotBlank()) makeup.add(s)
        }
        val atObj = json.optJSONObject("takenAt")
        val at = HashMap<String, Long>()
        if (atObj != null) {
            val keys = atObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = atObj.optLong(k, 0L)
                if (v > 0L) at[k] = v
            }
        }
        MedicineReminder.restoreRecords(ctx, taken, makeup, at)
    }

    /** 解析云端文件内容：新的 backups 数组，或旧版单份快照（自动兼容）。 */
    private fun entriesOf(content: String?): List<Entry> {
        if (content.isNullOrBlank()) return emptyList()
        val root = try {
            JSONObject(content)
        } catch (_: Throwable) {
            return emptyList()
        }
        val out = ArrayList<Entry>()
        val arr = root.optJSONArray("backups")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val id = e.optString("id", "b$i")
                val time = e.optLong("time", 0L)
                out.add(Entry(id, time, e))
            }
            return out.sortedByDescending { it.time }
        }
        // v1 旧格式：根上直接是 taken / makeup / takenAt
        if (root.has("taken") || root.has("makeup")) {
            out.add(Entry("legacy", root.optLong("updatedAt", 0L), root))
        }
        return out
    }

    // ---------------- v1.0.0.119：跨设备 / 跨平台 ----------------

    /** 云端原始 JSON 地址：任意设备浏览器打开都能读到同一份备份数据。 */
    fun cloudUrl(): String = "$BASE_URL/$BIN_ID"

    /** 某份备份的短备份码：在另一台设备上粘贴即可定位同一份云端备份。 */
    fun backupCode(backupId: String): String = "$CODE_PREFIX$BIN_ID|$backupId"

    /** 把一份备份转成平台通用 JSON：其它平台只需认 taken / makeup / takenAt 三个字段。 */
    private fun portableOf(entry: Entry): JSONObject = JSONObject()
        .put("format", PORTABLE_FORMAT)
        .put("schema", PORTABLE_SCHEMA)
        .put("app", "com.baigao.countdown")
        .put("exportedAt", System.currentTimeMillis())
        .put("backup", entry.json)

    /** 取某份备份的通用 JSON 文本，供复制 / 分享给其它平台。 */
    fun exportPortable(backupId: String, cb: (TextResult) -> Unit) {
        executor.execute {
            try {
                val entries = entriesOf(remoteState())
                val hit = entries.firstOrNull { it.id == backupId }
                if (hit == null) {
                    cb(TextResult(false, "云端找不到这份备份（$backupId），请重新点「跨设备 / 平台」查看")); return@execute
                }
                cb(TextResult(true, "", portableOf(hit).toString(2)))
            } catch (e: Throwable) {
                cb(TextResult(false, e.message ?: "网络异常：未知错误"))
            }
        }
    }

    /**
     * 从备份码或通用 JSON 恢复（跨设备 / 跨平台入口）。
     * - CDM1|bin|id：从同一个云端 bin 里取那份备份；
     * - JSON：可带 format/schema 包装，也可直接是旧版单份快照。
     */
    fun restoreFromPortable(ctx: Context, raw: String, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        executor.execute {
            try {
                val text = raw.trim()
                if (text.isEmpty()) {
                    cb(Result(false, "请先粘贴备份码或 JSON 内容")); return@execute
                }
                val entry: Entry
                if (text.startsWith(CODE_PREFIX)) {
                    val parts = text.split("|")
                    if (parts.size < 3 || parts[1] != BIN_ID) {
                        cb(Result(false, "备份码不对：应为 CDM1|云端编号|备份编号，且来自同一个云端")); return@execute
                    }
                    val entries = entriesOf(remoteState())
                    val hit = entries.firstOrNull { it.id == parts[2] }
                    if (hit == null) {
                        cb(Result(false, "云端找不到这份备份（${parts[2]}），请确认备份码有没有复制完整")); return@execute
                    }
                    entry = hit
                } else {
                    val root = try {
                        JSONObject(text)
                    } catch (_: Throwable) {
                        cb(Result(false, "粘贴的内容不是合法 JSON，也不是备份码")); return@execute
                    }
                    val snapshot = root.optJSONObject("backup") ?: root
                    if (!snapshot.has("taken") && !snapshot.has("makeup")) {
                        cb(Result(false, "这份 JSON 里没有吃药记录（taken / makeup）")); return@execute
                    }
                    entry = Entry("imported", snapshot.optLong("time", 0L), snapshot)
                }
                applySnapshot(app, entry.json)
                val s = entry.summary()
                cb(Result(true, "已跨设备 / 跨平台恢复吃药记录（${s.timeText}）：正常 ${s.normal} 天 · 补记 ${s.makeup} 天"))
            } catch (e: Throwable) {
                cb(Result(false, e.message ?: "网络异常：未知错误"))
            }
        }
    }

    // ---------------- 网络 ----------------

    /**
     * 免令牌 JSON bin 请求。GET 匿名读取；PUT 带 bin 自带写入密钥（不写日志）。
     * 返回值第一个是 HTTP 状态码，第二个是响应体。
     */
    private fun request(method: String, body: String?, write: Boolean): Pair<Int, String> {
        val conn = URL("$BASE_URL/$BIN_ID").openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", "countdown-android")
        if (write) conn.setRequestProperty("X-Bin-Key", BIN_KEY)
        if (body != null) {
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream == null) "" else BufferedReader(InputStreamReader(stream, "UTF-8")).use { r ->
                val sb = StringBuilder()
                var line = r.readLine()
                while (line != null) {
                    sb.append(line)
                    line = r.readLine()
                }
                sb.toString()
            }
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun errorText(code: Int, body: String): String {
        val msg = try {
            JSONObject(body).optString("message", "")
        } catch (_: Throwable) {
            ""
        }
        return when {
            code == 401 || code == 403 -> "云端服务拒绝写入（$code），请稍后再试${if (msg.isBlank()) "" else "：$msg"}"
            code == 404 -> "云端还没有吃药备份记录，先备份一次吧"
            code <= 0 -> "连不上云端，请检查网络"
            msg.isNotBlank() -> "云端返回错误（$code）：$msg"
            else -> "云端返回错误（$code）"
        }
    }

    /** 匿名读取云端文件全文。 */
    private fun remoteState(): String {
        val (code, body) = request("GET", null, false)
        if (code == 404) return ""
        if (code !in 200..299) throw IllegalStateException(errorText(code, body))
        // 只接受合法 JSON，正常是 {"v":2,"backups":[...]}
        try {
            JSONObject(body)
        } catch (_: Throwable) {
            throw IllegalStateException("云端备份文件格式不对，暂时无法操作")
        }
        return body
    }

    // ---------------- 对外操作 ----------------

    /**
     * 列出云端全部备份（匿名，不需要令牌）。
     * 成功但云端一个备份都没有时 ok=true、backups 为空，交给弹窗给「没有备份」的提示。
     */
    fun listBackups(ctx: Context, cb: (ListResult) -> Unit) {
        executor.execute {
            try {
                val content = remoteState()
                val summaries = entriesOf(content).map { it.summary() }
                cb(ListResult(true, "", summaries))
            } catch (e: Throwable) {
                cb(ListResult(false, e.message ?: "网络异常：未知错误"))
            }
        }
    }

    /**
     * 静默保活：把云端原文原样回写一次，重置免费 bin 的 30 天有效期。
     * 每 7 天最多一次，失败完全静默（不影响任何界面），只有云端已有备份时才写。
     */
    fun touch(ctx: Context) {
        val app = ctx.applicationContext
        executor.execute {
            try {
                val now = System.currentTimeMillis()
                val last = prefs(app).getLong(KEY_LAST_TOUCH, 0L)
                if (now - last < TOUCH_INTERVAL) return@execute
                val content = remoteState()
                if (content.isBlank()) return@execute
                val entries = entriesOf(content)
                if (entries.isEmpty()) return@execute
                val (code, _) = request("PUT", content, true)
                if (code in 200..299) prefs(app).edit().putLong(KEY_LAST_TOUCH, now).apply()
            } catch (_: Throwable) {
                // 保活失败不影响任何功能
            }
        }
    }

    /** 新建一份云端备份（追加到 backups 数组，不覆盖旧备份），不需要令牌。 */
    fun backup(ctx: Context, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        executor.execute {
            try {
                val content = remoteState()
                val root = if (content.isNotBlank()) {
                    try {
                        JSONObject(content)
                    } catch (_: Throwable) {
                        JSONObject()
                    }
                } else JSONObject()

                val arr = root.optJSONArray("backups") ?: JSONArray()
                // 旧版单份格式先转成一份备份，避免升级后第一次备份把老记录弄丢
                if (root.optJSONArray("backups") == null && (root.has("taken") || root.has("makeup"))) {
                    arr.put(
                        JSONObject()
                            .put("id", "legacy")
                            .put("time", root.optLong("updatedAt", 0L))
                            .put("taken", root.optJSONArray("taken") ?: JSONArray())
                            .put("makeup", root.optJSONArray("makeup") ?: JSONArray())
                            .put("takenAt", root.optJSONObject("takenAt") ?: JSONObject())
                    )
                }
                val now = System.currentTimeMillis()
                val id = "b$now-" + UUID.randomUUID().toString().take(8)
                arr.put(newSnapshot(app, id, now))

                val cloudRoot = JSONObject().put("v", 2).put("backups", arr)
                val (pc, pb) = request("PUT", cloudRoot.toString(), true)
                if (pc in 200..299) {
                    prefs(app).edit().putLong(KEY_LAST_SYNC, now).apply()
                    cb(Result(true, "已在云端创建新的吃药备份记录：$id"))
                } else {
                    cb(Result(false, errorText(pc, pb)))
                }
            } catch (e: Throwable) {
                cb(Result(false, e.message ?: "网络异常：未知错误"))
            }
        }
    }

    /** 按备份 id 恢复（会整份覆盖本机记录），匿名读取，不需要令牌。 */
    fun restore(ctx: Context, backupId: String, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        executor.execute {
            try {
                val content = remoteState()
                val entries = entriesOf(content)
                if (entries.isEmpty()) {
                    cb(Result(false, "云端目前没有吃药备份记录，无法从云端恢复")); return@execute
                }
                val hit = entries.firstOrNull { it.id == backupId } ?: entries.first()
                applySnapshot(app, hit.json)
                val s = hit.summary()
                cb(Result(true, "已从云端恢复这份备份（${s.timeText}）：正常 ${s.normal} 天 · 补记 ${s.makeup} 天"))
            } catch (e: Throwable) {
                cb(Result(false, e.message ?: "网络异常：未知错误"))
            }
        }
    }

    /**
     * v1.0.0.77：从云端删除选中的一份或多份备份，只删云端，不动本机吃药记录。
     * 删除后云端仍保留其它备份；全删完会留下 {"v":2,"backups":[]}，下次备份可继续追加。
     */
    fun deleteBackups(ctx: Context, ids: Set<String>, cb: (Result) -> Unit) {
        executor.execute {
            try {
                val content = remoteState()
                val entries = entriesOf(content)
                if (entries.isEmpty()) {
                    cb(Result(false, "云端目前没有吃药备份记录，无需删除")); return@execute
                }
                val targets = entries.filter { it.id in ids }
                if (targets.isEmpty()) {
                    cb(Result(false, "选中的备份已经不在云端了，请重新点「删除记录」查看")); return@execute
                }
                val kept = entries.filterNot { it.id in ids }
                val arr = JSONArray()
                kept.forEach { arr.put(it.json) }
                // 旧版单份格式一旦发生删除就统一升级成 v2 数组，避免删完后又冒出来
                val cloudRoot = JSONObject().put("v", 2).put("backups", arr)
                val (code, body) = request("PUT", cloudRoot.toString(), true)
                if (code in 200..299) {
                    val msg = if (kept.isEmpty()) {
                        "已从云端删除 ${targets.size} 个吃药备份记录，云端现在没有备份了。"
                    } else {
                        "已从云端删除 ${targets.size} 个吃药备份记录，还剩 ${kept.size} 个。"
                    }
                    cb(Result(true, msg))
                } else {
                    cb(Result(false, errorText(code, body)))
                }
            } catch (e: Throwable) {
                cb(Result(false, e.message ?: "网络异常：未知错误"))
            }
        }
    }
}
