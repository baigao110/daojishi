package com.baigao.countdown

import android.app.Activity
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
 * 30 秒显示 00:00/00:30，9999 年则用「天」为单位显示。
 */
class VideoTimerActivity : Activity() {

    companion object {
        const val EXTRA_END_AT = "video_timer_end_at"
        const val EXTRA_TITLE = "video_timer_title"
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

    private val tick = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            val left = endAt - System.currentTimeMillis()
            if (left <= 0) {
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
        totalMillis = endAt - System.currentTimeMillis()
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

        progressTv.text = "00:00 / ${clock(totalMillis)}"
        titleTv.text = "$timerTitle · 随机相声 / 小品"
        loadingTv.text = "正在准备视频…"
        findViewById<Button>(R.id.timerVideoClose).setOnClickListener { finish() }

        // VideoView 没有 setLooping()，续播统一交给 onCompletion → playNext()
        videoView.setOnPreparedListener { mp ->
            mp.setVolume(1f, 1f)
            loadingTv.visibility = View.GONE
            everPlayed = true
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

        startRandomSequence()
        handler.postDelayed(tick, 250L)
    }

    /** 后台随机段序 + 边播边预下载，队列满时自动等播放消耗，避免缓存无上限增长。 */
    private fun startRandomSequence() {
        downloadThread = Thread {
            var first = true
            while (!cancelled.get()) {
                for (clip in TimerVideoClips.CLIPS.shuffled()) {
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
        titleTv.text = "$timerTitle · ${next.clip.title}（画面带字幕）"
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

    /** 9999 年这类超长计时器用「天」显示，否则正常 HH:MM:SS / MM:SS。 */
    private fun clock(ms: Long): String {
        val sec = ms / 1000L
        val day = sec / 86400L
        val h = (sec % 86400L) / 3600L
        val m = (sec % 3600L) / 60L
        val s = sec % 60L
        return if (day > 0) "${day}天${String.format("%02d:%02d:%02d", h, m, s)}"
               else if (h > 0) String.format("%d:%02d:%02d", h, m, s)
               else String.format("%02d:%02d", m, s)
    }

    override fun onDestroy() {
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
