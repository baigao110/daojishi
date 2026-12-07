package com.baigao.countdown

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

/**
 * v1.0.0.83：公开的相声 / 小品视频片段（HTTPS 直链、画面自带中文字幕）。
 * 只记地址不打包进 APK；首次点「视频」时下载到应用私有 cache 目录，之后重复播放直接读本地文件。
 * 计时器比片段长时按顺序接着放下一段（随机打乱，放完一轮再打乱），
 * 所以 9999 年这种超长计时器也是一直有画面，不会黑屏。
 */
object TimerVideoClips {
    data class Clip(val title: String, val url: String)

    val CLIPS = listOf(
        Clip("相声《要条件》", "https://vd2.bdstatic.com/mda-kgah4byryi8gsqk8/v1-cae/mda-kgah4byryi8gsqk8.mp4"),
        Clip("相声《我的儿子》", "https://vdse.bdstatic.com//f27179e048a85dd2f00d16f6a13ac370.mp4"),
        Clip("小品《狗不理包子》", "https://vd2.bdstatic.com/mda-jdqwqnk1xxszhw8c/mda-jdqwqnk1xxszhw8c.mp4"),
        Clip("相声《两个弄潮儿》", "https://vd3.bdstatic.com/mda-mkqdhm17rs7198m6/hd/cae_h264/1637859905115117938/mda-mkqdhm17rs7198m6.mp4")
    )
}

/**
 * 计时器卡片的「视频」按钮打开这一页：随机相声 / 小品一直播到计时器归零。
 *
 * 无缓冲的关键：整段视频**下载完成后**才交给 VideoView，播的是本地文件；
 * 后台线程边播边预下载接下来两段，切换时直接取本地文件，不会卡在网络上。
 * 左上角 250ms 刷新一次「已播 / 计时器总时长」，1 分钟显示 00:00/01:00、
 * 30 秒显示 00:00/00:30；超 24 小时按「年/月/日/时/分/秒」显示，
 * 9999 年计时器约显示 9998年X月X日X时X分X秒。
 */
class VideoTimerActivity : Activity() {

    companion object {
        const val EXTRA_END_AT = "video_timer_end_at"
        const val EXTRA_TITLE = "video_timer_title"
        const val EXTRA_ID = "video_timer_id"
        const val EXTRA_RESUME = "video_timer_resume"

        private const val PREFS = "timer_video_progress"
        private fun keyFor(id: String) = "state_$id"

        /** 读某条计时器上次没播完的进度；没有 / 损坏都返回 null。 */
        fun savedState(ctx: Context, id: String): JSONObject? {
            if (id.isBlank()) return null
            val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(keyFor(id), null) ?: return null
            return try {
                JSONObject(raw)
            } catch (_: Exception) {
                null
            }
        }

        /** 清掉某条计时器的续播记录（选「播放新视频」或计时器到点时调用）。 */
        fun clearSaved(ctx: Context, id: String) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(keyFor(id)).apply()
        }

        /** 记住刚看过的那段，选「播放新视频」时优先避开，免得像是没换。 */
        fun markLast(ctx: Context, id: String, url: String) {
            if (id.isBlank() || url.isBlank()) return
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("last_$id", url).apply()
        }

        fun lastUrl(ctx: Context, id: String): String? =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last_$id", null)
    }

    private data class Ready(val clip: TimerVideoClips.Clip, val file: File)

    private val handler = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    // 只预存两段：够切换用，又不至于一次占掉几十 MB 流量
    private val ready = LinkedBlockingQueue<Ready>(2)
    private var downloadThread: Thread? = null
    private lateinit var videoView: VideoView
    private lateinit var progressTv: TextView
    private lateinit var titleTv: TextView
    private lateinit var loadingTv: TextView
    private var endAt = 0L
    private var totalMillis = 0L
    private var timerTitle = "计时器"
    private var everPlayed = false
    // 超 24 小时的计时器统一用「年月日时分秒」格式，已播和总时长保持一致
    private var useYmd = false
    // v1.0.0.86：中途退出 / 关闭时记下当前段与位置，回来时可选接着播
    private var timerId = ""
    private var currentClip: TimerVideoClips.Clip? = null
    private var resumeUrl: String? = null
    private var resumePos = 0
    private var pendingSeek = 0
    private var reachedEnd = false

    private val tick = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            val left = endAt - System.currentTimeMillis()
            if (left <= 0) {
                reachedEnd = true
                clearSaved(this@VideoTimerActivity, timerId)
                finish()
                return
            }
            val played = (totalMillis - left).coerceIn(0L, totalMillis)
            progressTv.text = "${clock(played)} / ${clock(totalMillis)}"
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        endAt = intent.getLongExtra(EXTRA_END_AT, 0L)
        timerTitle = intent.getStringExtra(EXTRA_TITLE) ?: "计时器"
        timerId = intent.getStringExtra(EXTRA_ID) ?: ""
        if (intent.getBooleanExtra(EXTRA_RESUME, false)) {
            val st = savedState(this, timerId)
            resumeUrl = st?.optString("url")
            resumePos = st?.optInt("pos", 0) ?: 0
        }
        totalMillis = endAt - System.currentTimeMillis()
        useYmd = totalMillis >= 86400000L
        if (totalMillis < 1000L) {
            Toast.makeText(this, "这个计时器已经到点了", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContentView(R.layout.activity_video_timer)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        videoView = findViewById(R.id.timerVideoView)
        progressTv = findViewById(R.id.timerVideoProgress)
        titleTv = findViewById(R.id.timerVideoTitle)
        loadingTv = findViewById(R.id.timerVideoLoading)

        progressTv.text = "${clock(0L)} / ${clock(totalMillis)}"
        titleTv.text = "$timerTitle · 随机相声 / 小品"
        loadingTv.text = "正在准备视频…"
        findViewById<Button>(R.id.timerVideoClose).setOnClickListener { finish() }

        // VideoView 没有 setLooping()，续播统一交给 onCompletion → playNext()
        videoView.setOnPreparedListener { mp ->
            mp.setVolume(1f, 1f)
            loadingTv.visibility = View.GONE
            everPlayed = true
            // 选「继续播放」时从上次的秒数接上，只接一次
            if (pendingSeek > 0) {
                try {
                    videoView.seekTo(pendingSeek)
                } catch (_: Exception) {
                }
                pendingSeek = 0
            }
            videoView.start()
        }
        videoView.setOnCompletionListener { playNext() }
        videoView.setOnErrorListener { _, _, _ ->
            if (!everPlayed) {
                loadingTv.visibility = View.VISIBLE
                loadingTv.text = "这段视频暂时放不了，正在换下一段…"
            }
            playNext()
            true
        }

        // 选「播放新视频」时优先避开刚看过的那段，免得像是没换
        val exclude = if (intent.getBooleanExtra(EXTRA_RESUME, false)) null else lastUrl(this, timerId)
        startRandomSequence(resumeUrl, exclude)
        handler.postDelayed(tick, 250L)
    }

    /**
     * 后台随机段序 + 边播边预下载，队列满时自动等播放消耗，避免缓存无上限增长。
     * @param initialUrl 选「继续播放」时要先接上的那一段；其余情况为 null 走随机。
     */
    private fun startRandomSequence(initialUrl: String?, excludeUrl: String?) {
        downloadThread = Thread {
            var first = true
            val initial = TimerVideoClips.CLIPS.find { it.url == initialUrl }
            if (initial != null && !cancelled.get()) {
                try {
                    handler.post {
                        if (!everPlayed) loadingTv.text = "正在加载 ${initial.title}…"
                    }
                    val f = cacheOrDownload(initial) { pct ->
                        handler.post {
                            if (!everPlayed) loadingTv.text = "正在加载 ${initial.title}… $pct%"
                        }
                    }
                    if (f != null && f.length() > 1024L) {
                        ready.put(Ready(initial, f))
                        first = false
                        handler.post { playNext() }
                    }
                } catch (_: InterruptedException) {
                    return@Thread
                } catch (_: Exception) {
                    // 这一段不可用就按随机顺序重新挑
                }
            }
            while (!cancelled.get()) {
                // 每轮重新打乱；「播放新视频」时把刚看过的那段排到最后
                val pool = if (excludeUrl.isNullOrBlank()) {
                    TimerVideoClips.CLIPS.shuffled()
                } else {
                    TimerVideoClips.CLIPS.filter { it.url != excludeUrl }.shuffled() +
                            TimerVideoClips.CLIPS.filter { it.url == excludeUrl }
                }
                for (clip in pool) {
                    if (cancelled.get()) return@Thread
                    try {
                        handler.post {
                            if (!everPlayed) loadingTv.text = "正在加载 ${clip.title}…"
                        }
                        val f = cacheOrDownload(clip) { pct ->
                            handler.post {
                                if (!everPlayed) loadingTv.text = "正在加载 ${clip.title}… $pct%"
                            }
                        }
                        if (f == null || f.length() <= 1024L) continue
                        ready.put(Ready(clip, f))
                        if (first) {
                            first = false
                            handler.post { playNext() }
                        }
                    } catch (_: InterruptedException) {
                        return@Thread
                    } catch (_: Exception) {
                        // 这一段连不上 / 文件坏了就换下一段，不中断整轮
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    /** 一段放完就取下一段；下一段还没下好时把当前这段从头再放，中间不留黑屏。 */
    private fun playNext() {
        if (isFinishing || isDestroyed || cancelled.get()) return
        val next = ready.poll()
        if (next == null) {
            try {
                videoView.seekTo(0)
                videoView.start()
            } catch (_: Exception) {
            }
            return
        }
        currentClip = next.clip
        titleTv.text = "$timerTitle · ${next.clip.title}（画面带字幕）"
        // 只有续播那一段需要从上次的位置接着放，之后切段都从头开始
        pendingSeek = if (next.clip.url == resumeUrl && resumePos > 0) {
            val p = resumePos
            resumeUrl = null
            resumePos = 0
            p
        } else 0
        videoView.setVideoPath(next.file.absolutePath)
    }

    /**
     * 下载到应用私有缓存（不申请存储权限、不写日志）。
     * 文件名取 URL 的 MD5，避免中文 / 特殊字符做文件名；已完整缓存过就直接复用。
     */
    private fun cacheOrDownload(
        clip: TimerVideoClips.Clip,
        onProgress: (Int) -> Unit
    ): File? {
        val dir = File(cacheDir, "timer_videos")
        if (!dir.exists() && !dir.mkdirs()) return null
        val key = MessageDigest.getInstance("MD5")
            .digest(clip.url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val target = File(dir, "$key.mp4")
        if (target.exists() && target.length() > 1024L) return target

        val part = File(dir, "$key.part")
        if (part.exists()) part.delete()
        var conn: HttpURLConnection? = null
        try {
            conn = URL(clip.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            conn.connect()
            val code = conn.responseCode
            if (code !in 200..299) return null
            val total = conn.contentLength.toLong()
            val buf = ByteArray(64 * 1024)
            var readTotal = 0L
            var lastPct = -1
            FileOutputStream(part).use { out ->
                conn.inputStream.use { input ->
                    while (true) {
                        if (cancelled.get()) return null
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        if (total > 0) {
                            val pct = (readTotal * 100 / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (readTotal < 1024L) return null
            if (!part.renameTo(target)) {
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) return null
            }
            return target
        } finally {
            conn?.disconnect()
            if (part.exists() && !target.exists()) part.delete()
        }
    }

    /**
     * 进度文案：总时长超 24 小时就按「N年N月N日N时N分N秒」显示（按 365.25 天/年换算，
     * 9999 年计时器约显示 9998年X月X日X时X分X秒），已播和总时长同格式；
     * 24 小时内仍是大家熟悉的 HH:MM:SS / MM:SS。
     */
    private fun clock(ms: Long): String {
        if (!useYmd) {
            val sec = ms / 1000L
            val h = sec / 3600L
            val m = (sec % 3600L) / 60L
            val s = sec % 60L
            return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
                   else String.format("%02d:%02d", m, s)
        }
        var left = ms.coerceAtLeast(0L)
        val years = left / 31557600000L      // 365.25 天
        left %= 31557600000L
        val months = left / 2629800000L      // 365.25 / 12 天
        left %= 2629800000L
        val days = left / 86400000L
        left %= 86400000L
        val hours = left / 3600000L
        left %= 3600000L
        val minutes = left / 60000L
        val seconds = (left % 60000L) / 1000L
        return "${years}年${months}月${days}日${hours}时${minutes}分${seconds}秒"
    }

    /** 中途退出 / 关闭时记下当前段和秒数，下次点视频可接着播；到点了就清掉记录。 */
    private fun saveProgress() {
        if (reachedEnd || timerId.isBlank() || !everPlayed) return
        val clip = currentClip ?: return
        if (endAt <= System.currentTimeMillis()) return
        val pos = try {
            videoView.currentPosition
        } catch (_: Exception) {
            0
        }
        if (pos <= 0) return
        try {
            val state = JSONObject().apply {
                put("url", clip.url)
                put("pos", pos)
                put("endAt", endAt)
            }
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(keyFor(timerId), state.toString()).apply()
        } catch (_: Exception) {
        }
    }

    override fun onPause() {
        saveProgress()
        super.onPause()
    }

    override fun onDestroy() {
        saveProgress()
        cancelled.set(true)
        handler.removeCallbacks(tick)
        downloadThread?.interrupt()
        try {
            videoView.stopPlayback()
        } catch (_: Exception) {
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }
}
