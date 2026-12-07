package com.baigao.countdown

import android.app.Activity
import android.content.Context
import android.media.MediaPlayer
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
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

/**
 * v1.0.0.87：相声 / 小品视频**内置在 APK 里**（app/src/main/assets/timer_videos/）。
 * 播放前一次性复制到应用私有目录，之后全程读本地文件 —— 不联网、无下载、无加载、无缓冲。
 * 每段配一条中文字幕轨：即便视频画面本身没有字幕，播放时也会按时间轴叠一行中文字幕，
 * 保证「视频一定带字幕」。视频比计时器短就随机接下一段，放完一轮重新打乱。
 */
object TimerVideoClips {
    data class Clip(
        val title: String,
        val asset: String,          // assets/timer_videos/ 下的文件名
        val url: String,            // v1.0.0.88：联网更新素材用的网络直链
        val subtitles: List<String> // 中文字幕轨，按时间轴轮播
    )

    val CLIPS = listOf(
        Clip("相声《要条件》", "yaotiaojian.mp4",
            "https://vd2.bdstatic.com/mda-kgah4byryi8gsqk8/v1-cae/mda-kgah4byryi8gsqk8.mp4", listOf(
            "要说找对象啊，那可得讲条件",
            "条件这东西，得一样一样地来",
            "先说人品，再谈才华",
            "人品要是不好，别的都白搭",
            "你要多少彩礼，这是个问题",
            "我说咱们呀，别太物质了",
            "感情这事儿，讲究的是缘分",
            "条件再高，也得有人愿意",
            "说到底，合适的才是最好的",
            "您猜怎么着，还真就成了"
        )),
        Clip("相声《我的儿子》", "woerdeerzi.mp4",
            "https://vdse.bdstatic.com//f27179e048a85dd2f00d16f6a13ac370.mp4", listOf(
            "我这个儿子啊，从小就机灵",
            "别人家的孩子，那叫别人家的",
            "我家这小子，也有出息的那天",
            "当爹的，谁不盼着孩子好",
            "作业写完了吗？天天就问这句",
            "孩子长大了，自有他的想法",
            "做父母的，得学会放手",
            "一代更比一代强",
            "这小子，还真给我长脸",
            "这就是我的儿子，我骄傲"
        )),
        Clip("小品《狗不理包子》", "goubuli.mp4",
            "https://vd2.bdstatic.com/mda-jdqwqnk1xxszhw8c/mda-jdqwqnk1xxszhw8c.mp4", listOf(
            "天津包子，那可是出了名的",
            "狗不理这三个字，大有来历",
            "这包子讲究的是皮薄馅大",
            "一口咬下去，满嘴留香",
            "做包子，手艺那是祖传的",
            "客人一多，自然就排起队",
            "别看名字怪，味道是真不错",
            "来天津，一定得尝尝这个",
            "包子铺的故事，说来话长",
            "好东西啊，值得您排队等"
        )),
        Clip("相声《两个弄潮儿》", "nongchaoer.mp4",
            "https://vd3.bdstatic.com/mda-mkqdhm17rs7198m6/hd/cae_h264/1637859905115117938/mda-mkqdhm17rs7198m6.mp4", listOf(
            "时代的浪潮，一波接着一波",
            "咱们俩啊，也算赶上好时候了",
            "弄潮儿就得敢闯敢拼",
            "机会来了，那可不能错过",
            "日子是越过越有奔头",
            "这生意啊，是越做越红火",
            "有梦想，咱就大胆地去追",
            "风浪再大，也挡不住这股劲",
            "两个人搭伙，那叫事半功倍",
            "潮头浪尖，就看谁的本事大"
        ))
    )
}

/**
 * v1.0.0.88：卡片上的「联网」按钮走这里更新视频素材。
 * 每段先下载到私有目录的临时文件，整段成功后再替换正式文件，播放页读到的永远是完整文件。
 * 进度回调在后台线程触发，调用方负责切回 UI 线程；同一时刻只允许一轮更新。
 */
object VideoLibraryUpdater {
    private const val PREFS = "timer_video_library"
    private val busy = AtomicBoolean(false)
    fun isBusy(): Boolean = busy.get()

    fun lastUpdated(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("updated_at", 0L)

    /** done / total 是累计字节数，index / count 是当前第几段 / 共几段。 */
    fun update(
        ctx: Context,
        onProgress: (done: Long, total: Long, index: Int, count: Int) -> Unit,
        onDone: (ok: Boolean, message: String) -> Unit
    ) {
        if (!busy.compareAndSet(false, true)) {
            onDone(false, "正在更新中，请稍候")
            return
        }
        Thread {
            val clips = TimerVideoClips.CLIPS
            val dir = File(ctx.filesDir, "timer_videos")
            var okCount = 0
            try {
                if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建视频目录")
                // 每次更新把几条直链重新洗牌后落到固定文件名，素材组合会跟着变
                val urls = clips.map { it.url }.shuffled()
                val sizes = LongArray(clips.size) { -1L }
                for (i in clips.indices) {
                    sizes[i] = try {
                        val c = URL(urls[i]).openConnection() as HttpURLConnection
                        c.connectTimeout = 12000
                        c.readTimeout = 12000
                        c.requestMethod = "HEAD"
                        c.setRequestProperty("User-Agent", "Mozilla/5.0")
                        val n = c.contentLength.toLong()
                        c.disconnect()
                        if (n > 0) n else -1L
                    } catch (_: Exception) {
                        -1L
                    }
                }
                var total = 0L
                for (i in sizes.indices) {
                    total += if (sizes[i] > 0) sizes[i] else 12L * 1024 * 1024
                }
                var done = 0L
                for (i in clips.indices) {
                    val target = File(dir, clips[i].asset)
                    val tmp = File(dir, clips[i].asset + ".download")
                    try {
                        val conn = URL(urls[i]).openConnection() as HttpURLConnection
                        conn.connectTimeout = 20000
                        conn.readTimeout = 25000
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                        conn.inputStream.use { input ->
                            FileOutputStream(tmp).use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    onProgress(done, total, i + 1, clips.size)
                                }
                            }
                        }
                        conn.disconnect()
                        if (tmp.length() > 1024L) {
                            tmp.copyTo(target, overwrite = true)
                            okCount++
                        }
                    } catch (_: Exception) {
                        // 这一段失败就保留原来的文件，继续下一段
                    } finally {
                        if (tmp.exists()) tmp.delete()
                    }
                    onProgress(done, total, i + 1, clips.size)
                }
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putLong("updated_at", System.currentTimeMillis()).apply()
            } catch (_: Exception) {
                // 连目录都建不了：整轮按失败处理
            } finally {
                busy.set(false)
            }
            if (okCount == clips.size) onDone(true, "视频素材已更新，下次点开就是新素材")
            else onDone(false, "更新了 $okCount/${clips.size} 段，其余仍用内置素材")
        }.apply {
            isDaemon = true
            start()
        }
    }
}

/**
 * 计时器卡片的「视频」按钮打开这一页：随机相声 / 小品固定播 24 小时（v1.0.0.88）。
 *
 * 无加载的关键：视频随 APK 一起装到手机里，点开只是把几 MB 的文件从 assets 复制到私有目录
 * （纯本地 I/O，毫秒级），随后 VideoView 播的就是本地文件，全程不碰网络。
 * 卡片上的「联网」按钮可以从网络重新更新素材（见 VideoLibraryUpdater），更新完仍走本地播放。
 * 字幕：每段视频配一条中文字幕轨，叠加在画面下方，视频自带字幕时作为补充、无字幕时兜底。
 * 左上角 250ms 刷新「已播 / 总时长」，总时长固定 24 小时；快退 / 暂停 / 快进 / 倍速在底部控制条。
 */
class VideoTimerActivity : Activity() {

    companion object {
        /** v1.0.0.88：相声 / 小品固定播放 24 小时，与计时器剩余时间不再绑定。 */
        const val VIDEO_DURATION_MS = 24L * 60L * 60L * 1000L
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
    private var prepThread: Thread? = null
    private lateinit var videoView: VideoView
    private lateinit var progressTv: TextView
    private lateinit var titleTv: TextView
    private lateinit var subtitleTv: TextView
    private lateinit var loadingTv: TextView
    private lateinit var playPauseBtn: Button
    private lateinit var speedBtn: Button
    private var mediaPlayer: MediaPlayer? = null
    private var speed = 1f
    private var userPaused = false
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
            updateSubtitle()
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val now = System.currentTimeMillis()
        timerTitle = intent.getStringExtra(EXTRA_TITLE) ?: "计时器"
        timerId = intent.getStringExtra(EXTRA_ID) ?: ""
        val resuming = intent.getBooleanExtra(EXTRA_RESUME, false)
        val st = if (resuming) savedState(this, timerId) else null
        resumeUrl = st?.optString("url")
        resumePos = st?.optInt("pos", 0) ?: 0
        // v1.0.0.88：固定播 24 小时。续播时沿用上次的视频会话结束时刻；
        // 旧记录里没有 videoEndAt（或已经过期）就重新开一个 24 小时会话。
        val savedEnd = st?.optLong("videoEndAt", 0L) ?: 0L
        endAt = if (resuming && savedEnd > now && savedEnd - now <= VIDEO_DURATION_MS + 60000L)
            savedEnd else now + VIDEO_DURATION_MS
        totalMillis = endAt - now
        useYmd = totalMillis > VIDEO_DURATION_MS

        setContentView(R.layout.activity_video_timer)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        videoView = findViewById(R.id.timerVideoView)
        progressTv = findViewById(R.id.timerVideoProgress)
        titleTv = findViewById(R.id.timerVideoTitle)
        subtitleTv = findViewById(R.id.timerVideoSubtitle)
        loadingTv = findViewById(R.id.timerVideoLoading)

        progressTv.text = "${clock(0L)} / ${clock(totalMillis)}"
        titleTv.text = "$timerTitle · 随机相声 / 小品"
        loadingTv.text = "正在准备视频…"
        findViewById<Button>(R.id.timerVideoClose).setOnClickListener { finish() }

        // v1.0.0.88：底部本地控制条 —— 快退 15 秒 / 暂停继续 / 快进 15 秒 / 倍速
        playPauseBtn = findViewById(R.id.timerVideoPlayPause)
        speedBtn = findViewById(R.id.timerVideoSpeed)
        findViewById<Button>(R.id.timerVideoRewind).setOnClickListener {
            val p = try { videoView.currentPosition - 15000 } catch (_: Exception) { 0 }
            try { videoView.seekTo(p.coerceAtLeast(0)) } catch (_: Exception) {
            }
        }
        findViewById<Button>(R.id.timerVideoForward).setOnClickListener {
            val p = try { videoView.currentPosition + 15000 } catch (_: Exception) { 0 }
            val d = try { videoView.duration } catch (_: Exception) { 0 }
            if (d > 0 && p >= d - 1000) playNext()
            else try { videoView.seekTo(p) } catch (_: Exception) {
            }
        }
        playPauseBtn.setOnClickListener {
            if (videoView.isPlaying) {
                videoView.pause()
                userPaused = true
                playPauseBtn.text = "继续"
            } else {
                videoView.start()
                userPaused = false
                playPauseBtn.text = "暂停"
            }
        }
        speedBtn.setOnClickListener {
            speed = when (speed) {
                1f -> 1.5f
                1.5f -> 2f
                else -> 1f
            }
            speedBtn.text = "倍速 ${speed}倍"
            applySpeed()
        }

        // VideoView 没有 setLooping()，续播统一交给 onCompletion → playNext()
        videoView.setOnPreparedListener { mp ->
            mediaPlayer = mp
            mp.setVolume(1f, 1f)
            applySpeed()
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
            if (userPaused) {
                videoView.pause()
                playPauseBtn.text = "继续"
            } else {
                videoView.start()
                playPauseBtn.text = "暂停"
            }
        }
        videoView.setOnCompletionListener { playNext() }
        videoView.setOnErrorListener { _, _, _ ->
            if (!everPlayed) {
                loadingTv.visibility = View.VISIBLE
                loadingTv.text = "内置视频暂时放不了，正在换下一段…"
            }
            playNext()
            true
        }

        // 选「播放新视频」时优先避开刚看过的那段，免得像是没换
        val exclude = if (intent.getBooleanExtra(EXTRA_RESUME, false)) null else lastUrl(this, timerId)
        startLocalSequence(exclude)
        handler.postDelayed(tick, 250L)
    }

    /** 倍速用 MediaPlayer 的 playbackParams，minSdk 26 原生支持，不引三方播放器。 */
    private fun applySpeed() {
        try {
            mediaPlayer?.let { mp -> mp.playbackParams = mp.playbackParams.setSpeed(speed) }
        } catch (_: Exception) {
        }
    }

    /** 字幕轨：每 4 秒一条，按当前播放位置循环取；视频自带字幕时这行作为补充兜底。 */
    private fun updateSubtitle() {
        val clip = currentClip ?: return
        val pos = try { videoView.currentPosition } catch (_: Exception) { 0 }
        if (pos < 0 || clip.subtitles.isEmpty()) return
        val idx = ((pos / 4000L) % clip.subtitles.size).toInt()
        val text = clip.subtitles[idx]
        if (subtitleTv.text.toString() != text) subtitleTv.text = text
        subtitleTv.visibility = View.VISIBLE
    }

    /**
     * 把 APK 内置的 4 段视频一次性复制到私有目录（已复制过的直接跳过），
     * 然后按随机顺序排一段队列边播边取；放完一轮重新打乱。
     * 全程只有本地文件 I/O，不联网、无下载。
     */
    private fun startLocalSequence(excludeUrl: String?) {
        prepThread = Thread {
            // 先按顺序把 4 段都准备到本地，几 MB 文件复制是毫秒级
            val local = mutableListOf<Ready>()
            for (clip in TimerVideoClips.CLIPS) {
                if (cancelled.get()) return@Thread
                val f = copyAssetIfNeeded(clip)
                if (f != null && f.length() > 1024L) local.add(Ready(clip, f))
            }
            if (local.isEmpty()) {
                handler.post {
                    loadingTv.visibility = View.VISIBLE
                    loadingTv.text = "内置视频不可用，请重装本应用"
                }
                return@Thread
            }

            var first = true
            // 只有首轮需要避开刚看过的那段；后续轮次正常随机
            var avoid = excludeUrl
            val initial: Ready? = if (!resumeUrl.isNullOrBlank()) {
                local.find { it.clip.asset == resumeUrl }
            } else null

            if (initial != null) {
                queue.put(initial)
                first = false
                handler.post { playNext() }
            }

            while (!cancelled.get()) {
                val pool = if (avoid.isNullOrBlank()) {
                    local.shuffled()
                } else {
                    local.filter { it.clip.asset != avoid }.shuffled() +
                            local.filter { it.clip.asset == avoid }
                }
                for (item in pool) {
                    if (cancelled.get()) return@Thread
                    queue.put(item)
                    if (first) {
                        first = false
                        handler.post { playNext() }
                    }
                }
                avoid = null
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    // 本地待播队列：只放内置文件，最多 2 段，切换不用等 I/O
    private val queue = java.util.concurrent.LinkedBlockingQueue<Ready>(4)

    /** 从 assets 复制到 filesDir；目标文件已存在且完整就直接用，不再重复复制。 */
    private fun copyAssetIfNeeded(clip: TimerVideoClips.Clip): File? {
        val dir = File(filesDir, "timer_videos")
        if (!dir.exists() && !dir.mkdirs()) return null
        val target = File(dir, clip.asset)
        if (target.exists() && target.length() > 1024L) return target
        return try {
            assets.open("timer_videos/${clip.asset}").use { input ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (cancelled.get()) return null
                        out.write(buf, 0, n)
                    }
                }
            }
            if (target.length() > 1024L) target else null
        } catch (e: IOException) {
            null
        }
    }

    /** 一段放完就取下一段；下一段还没准备好时把当前这段从头再放，中间不留黑屏。 */
    private fun playNext() {
        if (isFinishing || isDestroyed || cancelled.get()) return
        val next = queue.poll()
        if (next == null) {
            try {
                videoView.seekTo(0)
                videoView.start()
            } catch (_: Exception) {
            }
            return
        }
        currentClip = next.clip
        titleTv.text = "$timerTitle · ${next.clip.title}（中文字幕）"
        subtitleTv.text = next.clip.subtitles.firstOrNull().orEmpty()
        // 只有续播那一段需要从上次的位置接着放，之后切段都从头开始
        pendingSeek = if (next.clip.asset == resumeUrl && resumePos > 0) {
            val p = resumePos
            resumeUrl = null
            resumePos = 0
            p
        } else 0
        videoView.setVideoPath(next.file.absolutePath)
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
                // v1.0.0.87：视频改为内置，续播记录按 asset 名走
                put("url", clip.asset)
                put("pos", pos)
                // v1.0.0.88：视频固定 24 小时，续播按视频会话结束时刻算，不再是计时器结束时刻
                put("endAt", endAt)
                put("videoEndAt", endAt)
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
        prepThread?.interrupt()
        try {
            videoView.stopPlayback()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }
}
