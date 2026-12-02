package com.baigao.countdown

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * v1.0.0.72（212 修订）：吃药记录的云端备份 / 恢复。
 *
 * 记录放在本仓库的固定文件里（[DATA_PATH]），不再需要「恢复码」：
 * - 上传：填一个勾 public_repo 的 GitHub 令牌，App 用 Contents API 把记录写进这个文件；
 * - 恢复：仓库是公开的，App 匿名 GET 同一个固定文件即可，**重装 / 换机后不用填令牌、
 *   不用填恢复码，直接点「从云端恢复」就能把记录找回来**；
 * - 连接云端时如果本机一条记录都没有，会先把云端那一份恢复回来，再继续自动上传。
 *
 * 令牌只存在本机 SharedPreferences（MODE_PRIVATE），不写日志、不进 APK。
 */
object MedicineCloudSync {

    /** 同步结果：ok=false 时 message 是可直接弹给用户看的中文原因。 */
    data class Result(val ok: Boolean, val message: String)

    private const val PREF = "medicine_cloud_sync"
    private const val KEY_TOKEN = "github_token"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val FILE_NAME = "medicine-records.json"
    private const val DATA_PATH = "/repos/baigao110/daojishi/contents/$FILE_NAME"
    private const val API = "https://api.github.com"

    /** 单线程串行上传，避免后台并发写同一份文件。 */
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "medicine-cloud-sync").apply { isDaemon = true }
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun token(ctx: Context): String = prefs(ctx).getString(KEY_TOKEN, "") ?: ""
    fun isConfigured(ctx: Context): Boolean = token(ctx).isNotBlank()

    /** 上次成功上传的时间文案（只显示到分钟，给设置区做状态提示）。 */
    fun lastSyncText(ctx: Context): String {
        val t = prefs(ctx).getLong(KEY_LAST_SYNC, 0L)
        if (t <= 0L) return "还没上传过"
        val s = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(t))
        return s
    }

    private fun saveToken(ctx: Context, token: String) {
        prefs(ctx).edit().putString(KEY_TOKEN, token.trim()).apply()
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_TOKEN).remove(KEY_LAST_SYNC).apply()
    }

    // ---------------- 记录 <-> JSON ----------------

    /** 把本机三份吃药记录打成一个 JSON 快照；taken / makeup 排序后写入，便于肉眼核对。 */
    private fun snapshot(ctx: Context): JSONObject {
        val taken = MedicineReminder.takenKeys(ctx)
        val makeup = MedicineReminder.makeupKeys(ctx)
        val at = JSONObject()
        for (k in taken) {
            val millis = MedicineReminder.takenTimeMillis(ctx, k)
            if (millis > 0L) at.put(k, millis)
        }
        return JSONObject()
            .put("v", 1)
            .put("updatedAt", System.currentTimeMillis())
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

    private fun countOf(json: JSONObject, field: String): Int =
        json.optJSONArray(field)?.length() ?: 0

    // ---------------- 网络 ----------------

    /**
     * GitHub API 请求。返回值第一个是 HTTP 状态码，第二个是响应体。
     * token 为空 = 匿名请求（恢复走这条，公开仓库文件可读）；令牌绝不写日志。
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
            code == 403 -> "访问被 GitHub 拒绝（令牌权限不够，写入要勾 public_repo；或调用次数用完）${if (msg.isBlank()) "" else "：$msg"}"
            code == 404 -> "云端还没有吃药记录备份，先点「连接云端」上传一次"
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

    // ---------------- 对外操作 ----------------

    /**
     * 连接云端：只需要令牌（写入用），不再需要恢复码。
     * 连接时本机空记录会先自动恢复云端那份，然后把当前快照上传一次。
     */
    fun setup(ctx: Context, token: String, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        executor.execute {
            val t = token.trim()
            if (t.isBlank()) {
                cb(Result(false, "请先填写 GitHub 令牌")); return@execute
            }
            try {
                // 先验证令牌：能读到自己的账号信息才算有效
                val (code, body) = request("GET", "/user", t, null)
                if (code !in 200..299) {
                    cb(Result(false, errorText(code, body))); return@execute
                }
                saveToken(app, t)
                // 重装 / 换机且本机空记录：先把云端那一份恢复回来，避免空快照覆盖云端
                val (rc, rb) = request("GET", DATA_PATH, "", null)
                if (rc in 200..299 && cloudFile(JSONObject(rb)) != null && MedicineReminder.takenCount(app) == 0) {
                    doRestore(app, null)
                }
                doUpload(app, cb)
            } catch (e: Throwable) {
                cb(Result(false, "网络异常：${e.message ?: "未知错误"}"))
            }
        }
    }

    /** 记录一变动就排一次上传；未填令牌时直接返回（恢复不受影响）。 */
    fun scheduleUpload(ctx: Context) {
        val app = ctx.applicationContext
        if (!isConfigured(app)) return
        executor.execute {
            try {
                doUpload(app, null)
            } catch (_: Throwable) {
                // 自动上传失败不能影响吃药记录本身，下次记录变动会再试
            }
        }
    }

    /** 手动上传，结果弹给用户。 */
    fun upload(ctx: Context, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        if (!isConfigured(app)) {
            cb(Result(false, "还没连接云端：请填 GitHub 令牌（勾 public_repo 权限）后点「连接云端」")); return
        }
        executor.execute {
            try {
                doUpload(app, cb)
            } catch (e: Throwable) {
                cb(Result(false, "网络异常：${e.message ?: "未知错误"}"))
            }
        }
    }

    private fun doUpload(ctx: Context, cb: ((Result) -> Unit)?) {
        val t = token(ctx)
        if (t.isBlank()) {
            cb?.invoke(Result(false, "还没连接云端：请先填令牌")); return
        }
        try {
            // 先读取当前文件的 sha（新建时文件不存在，404 属正常）
            var sha = ""
            val (gc, gb) = request("GET", DATA_PATH, t, null)
            if (gc in 200..299) {
                sha = JSONObject(gb).optString("sha", "")
            } else if (gc != 404) {
                cb?.invoke(Result(false, errorText(gc, gb))); return
            }
            val content = Base64.encodeToString(
                snapshot(ctx).toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP
            )
            val payload = JSONObject()
                .put("message", "倒计时 App 自动备份吃药记录")
                .put("content", content)
            if (sha.isNotBlank()) payload.put("sha", sha)
            val (code, body) = request("PUT", DATA_PATH, t, payload.toString())
            if (code in 200..299) {
                prefs(ctx).edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply()
                cb?.invoke(Result(true, "已上传到云端备份"))
            } else {
                cb?.invoke(Result(false, errorText(code, body)))
            }
        } catch (e: Throwable) {
            cb?.invoke(Result(false, "网络异常：${e.message ?: "未知错误"}"))
        }
    }

    /**
     * 从云端恢复（会覆盖本机吃药记录）。
     * 匿名读取仓库固定文件，**不要求填令牌 / 恢复码**，重装或换机直接点就能恢复。
     */
    fun restore(ctx: Context, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        executor.execute {
            try {
                doRestore(app, cb)
            } catch (e: Throwable) {
                cb(Result(false, "网络异常：${e.message ?: "未知错误"}"))
            }
        }
    }

    private fun doRestore(ctx: Context, cb: ((Result) -> Unit)?) {
        val (code, body) = request("GET", DATA_PATH, "", null)
        if (code !in 200..299) {
            cb?.invoke(Result(false, errorText(code, body))); return
        }
        val content = cloudFile(JSONObject(body))
        if (content == null) {
            cb?.invoke(Result(false, "云端备份里还没有吃药记录")); return
        }
        val json = try {
            JSONObject(content)
        } catch (_: Throwable) {
            cb?.invoke(Result(false, "云端记录格式不对，暂时无法恢复")); return
        }
        applySnapshot(ctx, json)
        cb?.invoke(Result(true, "已从云端恢复 ${countOf(json, "taken")} 天吃药记录"))
    }
}
