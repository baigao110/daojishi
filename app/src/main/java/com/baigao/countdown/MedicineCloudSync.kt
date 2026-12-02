package com.baigao.countdown

import android.content.Context
import android.util.Base64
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
 * v1.0.0.75：吃药记录的云端备份 / 恢复（仓库固定文件，可存多份备份）。
 *
 * 云端文件是 [DATA_PATH]，里面是一个 backups 数组，每次点「备份记录」就往数组里
 * 追加一份完整快照（含备份时刻、正常 / 补记天数、每条的精确时间），旧备份不会被覆盖：
 * - 备份：写操作要令牌（勾 public_repo），令牌只存本机 SharedPreferences，不写日志、不进 APK；
 * - 恢复：仓库是公开的，匿名 GET 即可列出 / 读取任意一份备份，**重装 / 换机不用填任何东西**；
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

    /** 内部用：一份备份的完整 JSON。 */
    private data class Entry(val id: String, val time: Long, val json: JSONObject) {
        fun summary(): BackupSummary {
            val taken = json.optJSONArray("taken")?.length() ?: 0
            val makeup = json.optJSONArray("makeup")?.length() ?: 0
            return BackupSummary(id, time, if (taken > makeup) taken - makeup else 0, makeup)
        }
    }

    private const val PREF = "medicine_cloud_sync"
    private const val KEY_TOKEN = "github_token"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val FILE_NAME = "medicine-records.json"
    private const val DATA_PATH = "/repos/baigao110/daojishi/contents/$FILE_NAME"
    private const val API = "https://api.github.com"

    /** 单线程串行访问云端文件，避免并发写同一份文件丢备份。 */
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "medicine-cloud-sync").apply { isDaemon = true }
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun token(ctx: Context): String = prefs(ctx).getString(KEY_TOKEN, "") ?: ""
    fun isConfigured(ctx: Context): Boolean = token(ctx).isNotBlank()

    /** 上次成功备份的时间文案（只显示到分钟）。 */
    fun lastSyncText(ctx: Context): String {
        val t = prefs(ctx).getLong(KEY_LAST_SYNC, 0L)
        if (t <= 0L) return "还没备份过"
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(t))
    }

    private fun saveToken(ctx: Context, token: String) {
        prefs(ctx).edit().putString(KEY_TOKEN, token.trim()).apply()
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY_TOKEN).remove(KEY_LAST_SYNC).apply()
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

    // ---------------- 网络 ----------------

    /**
     * GitHub API 请求。返回值第一个是 HTTP 状态码，第二个是响应体。
     * token 为空 = 匿名请求（恢复 / 列目录走这条），令牌绝不写日志。
     */
    private fun request(method: String, path: String, token: String, body: String?): Pair<Int, String> {
        val conn = URL(API + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        if (token.isNotBlank()) {
            conn.setRequestProperty("Authorization", "Bearer " + token.trim())
        }
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "countdown-android")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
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
            code == 401 -> "GitHub 令牌无效或已过期，请重新填一个（要勾 public_repo 权限）"
            code == 403 -> "访问被 GitHub 拒绝（令牌权限不够，写备份要勾 public_repo；或调用次数用完）${if (msg.isBlank()) "" else "：$msg"}"
            code == 404 -> "云端还没有吃药记录备份文件，先备份一次吧"
            code <= 0 -> "连不上 GitHub，请检查网络"
            msg.isNotBlank() -> "云端返回错误（$code）：$msg"
            else -> "云端返回错误（$code）"
        }
    }

    /** Contents API 返回的文件内容是 Base64（带换行），解码成记录 JSON 字符串。 */
    private fun cloudFile(json: JSONObject): String? {
        val content = json.optString("content", "").replace("\n", "")
        if (content.isBlank()) return null
        return try {
            String(Base64.decode(content, Base64.DEFAULT), Charsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    /** 匿名读取云端固定文件，拿文件 sha（写备份时 PUT 要带）。 */
    private fun remoteState(token: String): Pair<String, String> {
        val (code, body) = request("GET", DATA_PATH, token, null)
        if (code == 404) return "" to ""
        if (code !in 200..299) throw IllegalStateException(errorText(code, body))
        val json = try {
            JSONObject(body)
        } catch (_: Throwable) {
            throw IllegalStateException("云端备份文件格式不对，暂时无法操作")
        }
        return json.optString("sha", "") to (cloudFile(json) ?: "")
    }

    // ---------------- 对外操作 ----------------

    /**
     * 列出云端全部备份（匿名，不需要令牌）。
     * 成功但云端一个备份都没有时 ok=true、backups 为空，交给弹窗给「没有备份」的提示。
     */
    fun listBackups(ctx: Context, cb: (ListResult) -> Unit) {
        executor.execute {
            try {
                val (_, content) = remoteState("")
                val summaries = entriesOf(content).map { it.summary() }
                cb(ListResult(true, "", summaries))
            } catch (e: Throwable) {
                cb(ListResult(false, e.message ?: "网络异常：未知错误"))
            }
        }
    }

    /**
     * 新建一份云端备份（追加到 backups 数组，不覆盖旧备份）。
     * @param tokenInput 页面上填的令牌；留空时用本机已存的令牌。
     */
    fun backup(ctx: Context, tokenInput: String, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        val t = tokenInput.trim().ifBlank { token(app) }
        if (t.isBlank()) {
            cb(Result(false, "要先填一个勾 public_repo 权限的 GitHub 令牌，才能备份到云端")); return
        }
        executor.execute {
            try {
                val (code, body) = request("GET", "/user", t, null)
                if (code !in 200..299) {
                    cb(Result(false, errorText(code, body))); return@execute
                }
                saveToken(app, t)
                val (sha, content) = remoteState(t)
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
                val payload = JSONObject()
                    .put("message", "倒计时 App 备份吃药记录（$id）")
                    .put("content", Base64.encodeToString(
                        cloudRoot.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP
                    ))
                if (sha.isNotBlank()) payload.put("sha", sha)
                val (pc, pb) = request("PUT", DATA_PATH, t, payload.toString())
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
                val (_, content) = remoteState("")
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
}
