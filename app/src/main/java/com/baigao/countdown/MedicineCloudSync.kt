package com.baigao.countdown

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * v1.0.0.72：吃药记录的云端备份 / 恢复。
 *
 * 用用户自己的 GitHub 令牌把记录写成私有 Gist，Gist ID 就是「恢复码」：
 * - 第一次：点「创建云端备份」，App 建一个私有 Gist 并把恢复码显示出来，抄好保存；
 * - 以后：记录一变动就自动上传（后台线程，不卡界面）；
 * - 重装 / 换机：填回同一个令牌 + 恢复码，本地为空时自动把云端记录恢复回来，
 *   也可以在吃药日历里点「从云端恢复」手动覆盖。
 *
 * 令牌只存在本机 SharedPreferences（MODE_PRIVATE），不写日志、不进 APK、不上传任何地方；
 * 建议用只勾了 gist 权限的 GitHub 令牌。没有连接云端时所有函数都是空操作。
 */
object MedicineCloudSync {

    /** 同步结果：ok=false 时 message 是可直接弹给用户看的中文原因。 */
    data class Result(val ok: Boolean, val message: String)

    private const val PREF = "medicine_cloud_sync"
    private const val KEY_TOKEN = "github_token"
    private const val KEY_GIST_ID = "gist_id"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val FILE_NAME = "medicine-records.json"
    private const val GIST_DESC = "倒计时 App 吃药记录备份（自动创建，请勿删除）"
    private const val API = "https://api.github.com"

    /** 单线程串行上传，避免后台并发写同一份 Gist。 */
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "medicine-cloud-sync").apply { isDaemon = true }
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun token(ctx: Context): String = prefs(ctx).getString(KEY_TOKEN, "") ?: ""
    fun gistId(ctx: Context): String = prefs(ctx).getString(KEY_GIST_ID, "") ?: ""
    fun isConfigured(ctx: Context): Boolean = token(ctx).isNotBlank() && gistId(ctx).isNotBlank()

    /** 上次成功上传的时间文案（只显示到分钟，给设置区做状态提示）。 */
    fun lastSyncText(ctx: Context): String {
        val t = prefs(ctx).getLong(KEY_LAST_SYNC, 0L)
        if (t <= 0L) return "还没上传过"
        val s = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(t))
        return s
    }

    /** 用户填的恢复码可能是完整 Gist 链接，统一截成 ID。 */
    private fun normalizeGistId(raw: String): String = raw.trim()
        .substringAfterLast('/').substringBefore('?').substringBefore('#').trim()

    private fun saveConfig(ctx: Context, token: String, gistId: String) {
        prefs(ctx).edit()
            .putString(KEY_TOKEN, token.trim())
            .putString(KEY_GIST_ID, normalizeGistId(gistId))
            .apply()
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_TOKEN).remove(KEY_GIST_ID).remove(KEY_LAST_SYNC).apply()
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
     * GitHub API 请求。返回值第一个是 HTTP 状态码，第二个是响应体；
     * 只发 Bearer 令牌和固定 User-Agent，令牌绝不写日志。
     */
    private fun request(method: String, path: String, token: String, body: String?): Pair<Int, String> {
        val conn = URL(API + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("Authorization", "Bearer " + token.trim())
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
            code == 401 -> "GitHub 令牌无效或已过期，请重新填一个（要勾 gist 权限）"
            code == 403 -> "访问被 GitHub 拒绝（可能是令牌权限不够或调用次数用完）${if (msg.isBlank()) "" else "：$msg"}"
            code == 404 -> "找不到这个恢复码对应的云端备份，请核对 Gist ID"
            code <= 0 -> "连不上 GitHub，请检查网络"
            msg.isNotBlank() -> "云端返回错误（$code）：$msg"
            else -> "云端返回错误（$code）"
        }
    }

    private fun gistFile(json: JSONObject): String? {
        val files = json.optJSONObject("files") ?: return null
        val f = files.optJSONObject(FILE_NAME) ?: return null
        return f.optString("content", "").takeIf { it.isNotBlank() }
    }

    // ---------------- 对外操作 ----------------

    /**
     * 连接云端。gistId 为空 = 新建私有 Gist；非空 = 用别人给 / 上次抄下的恢复码接上，
     * 接上后如果本机一条记录都没有，就立刻把云端记录恢复回来（覆盖安装场景）。
     */
    fun setup(ctx: Context, token: String, gistId: String, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        executor.execute {
            val t = token.trim()
            if (t.isBlank()) {
                cb(Result(false, "请先填写 GitHub 令牌")); return@execute
            }
            try {
                var id = normalizeGistId(gistId)
                // 恢复码留空时先按令牌找本 App 以前建过的备份，避免重装后忘了恢复码又建一份空的
                if (id.isBlank()) {
                    val (listCode, listBody) = request("GET", "/gists?per_page=100", t, null)
                    if (listCode in 200..299) {
                        val arr = JSONArray(listBody)
                        for (i in 0 until arr.length()) {
                            val g = arr.optJSONObject(i) ?: continue
                            if (GIST_DESC == g.optString("description", "")) {
                                id = g.optString("id", "")
                                if (id.isNotBlank()) break
                            }
                        }
                    }
                }
                if (id.isBlank()) {
                    // 确实没有旧备份：新建一份私有 Gist，并把本机现有记录写进去
                    val payload = JSONObject()
                        .put("description", GIST_DESC)
                        .put("public", false)
                        .put("files", JSONObject().put(FILE_NAME, JSONObject().put("content", snapshot(app).toString())))
                    val (code, body) = request("POST", "/gists", t, payload.toString())
                    if (code !in 200..299) {
                        cb(Result(false, errorText(code, body))); return@execute
                    }
                    id = JSONObject(body).optString("id", "")
                    if (id.isBlank()) {
                        cb(Result(false, "云端没有返回备份编号，请稍后重试")); return@execute
                    }
                    saveConfig(app, t, id)
                    prefs(app).edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply()
                    cb(Result(true, "云端备份建好了！恢复码：$id\n请抄下来，重装 App 后填同一个令牌 + 这个恢复码就能找回记录。"))
                } else {
                    val (code, body) = request("GET", "/gists/$id", t, null)
                    if (code !in 200..299) {
                        cb(Result(false, errorText(code, body))); return@execute
                    }
                    if (gistFile(JSONObject(body)) == null) {
                        cb(Result(false, "这个恢复码对应的备份里没有吃药记录文件")); return@execute
                    }
                    saveConfig(app, t, id)
                    cb(Result(true, "已连上云端备份，之后记录变动会自动上传。"))
                    // 重装 / 换机：本机空记录时自动恢复云端那一份
                    if (MedicineReminder.takenCount(app) == 0) doRestore(app, null)
                }
            } catch (e: Throwable) {
                cb(Result(false, "网络异常：${e.message ?: "未知错误"}"))
            }
        }
    }

    /** 记录一变动就排一次上传；未配置云端时直接返回。 */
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
            cb(Result(false, "还没连接云端：请先填令牌并创建 / 连接备份")); return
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
        if (!isConfigured(ctx)) {
            cb?.invoke(Result(false, "还没连接云端")); return
        }
        val payload = JSONObject().put(
            "files",
            JSONObject().put(FILE_NAME, JSONObject().put("content", snapshot(ctx).toString()))
        )
        val (code, body) = request("PATCH", "/gists/${gistId(ctx)}", token(ctx), payload.toString())
        if (code in 200..299) {
            prefs(ctx).edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply()
            cb?.invoke(Result(true, "已上传到云端备份"))
        } else {
            cb?.invoke(Result(false, errorText(code, body)))
        }
    }

    /** 手动从云端恢复（会覆盖本机吃药记录）。 */
    fun restore(ctx: Context, cb: (Result) -> Unit) {
        val app = ctx.applicationContext
        if (!isConfigured(app)) {
            cb(Result(false, "还没连接云端：请先填令牌和恢复码")); return
        }
        executor.execute {
            try {
                doRestore(app, cb)
            } catch (e: Throwable) {
                cb(Result(false, "网络异常：${e.message ?: "未知错误"}"))
            }
        }
    }

    private fun doRestore(ctx: Context, cb: ((Result) -> Unit)?) {
        val (code, body) = request("GET", "/gists/${gistId(ctx)}", token(ctx), null)
        if (code !in 200..299) {
            cb?.invoke(Result(false, errorText(code, body))); return
        }
        val content = gistFile(JSONObject(body))
        if (content == null) {
            cb?.invoke(Result(false, "云端备份里还没有吃药记录")); return
        }
        val json = JSONObject(content)
        applySnapshot(ctx, json)
        cb?.invoke(Result(true, "已从云端恢复 ${countOf(json, "taken")} 天吃药记录"))
    }
}
