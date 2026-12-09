package com.baigao.countdown

import android.app.Activity
import android.content.Context
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

/**
 * v1.0.0.103：更新线程与播放线程共用一把文件锁。
 * 换名窗口里 setVideoPath / assets 复制若正好撞上 rename，MediaPlayer 会打开半截文件，
 * 轻则停在「正在准备视频…」，重则 native 层崩溃。素材改名与打开统一走这把锁。
 */
object VideoFileLock {
    fun <T> with(block: () -> T): T = synchronized(this) { block() }
}

/**
 * v1.0.0.87：相声 / 小品视频**内置在 APK 里**（app/src/main/assets/timer_videos/）。
 * 播放前一次性复制到应用私有目录，之后全程读本地文件 —— 不联网、无下载、无加载、无缓冲。
 * v1.0.0.89：字幕不再是预设台词，改为从视频**真实语音识别**得到的时间轴（见 TimerVideoSubtitles），
 * 逐字高亮跟着语音走，保证字幕与口型对齐。视频比计时器短就随机接下一段，按 24 小时素材池循环。
 */
object TimerVideoClips {
    data class Clip(
        val title: String,
        val asset: String,          // assets/timer_videos/ 下的文件名
        val url: String             // v1.0.0.88：联网更新素材用的网络直链
    )

    val CLIPS = listOf(
        Clip("相声《要条件》", "yaotiaojian.mp4",
            "https://vd2.bdstatic.com/mda-kgah4byryi8gsqk8/v1-cae/mda-kgah4byryi8gsqk8.mp4"),
        Clip("相声《我的儿子》", "woerdeerzi.mp4",
            "https://vdse.bdstatic.com//f27179e048a85dd2f00d16f6a13ac370.mp4"),
        Clip("小品《狗不理包子》", "goubuli.mp4",
            "https://vd2.bdstatic.com/mda-jdqwqnk1xxszhw8c/mda-jdqwqnk1xxszhw8c.mp4"),
        Clip("相声《两个弄潮儿》", "nongchaoer.mp4",
            "https://vd3.bdstatic.com/mda-mkqdhm17rs7198m6/hd/cae_h264/1637859905115117938/mda-mkqdhm17rs7198m6.mp4")
    )
}

/**
 * 卡片上的「联网」按钮走这里更新视频素材。
 * v1.0.0.92：整轮更新加固，专治「更新中途闪退 + 换出来不是完整版」——
 * 1. 4 段先下载到 .download 临时文件，按字节长度判定完整版（>= 4MB 且与 HEAD 长度一致，
 *    内置 40 秒片段约 1.3MB 进不来）。v1.0.0.91 曾用 MediaMetadataRetriever 读时长，
 *    部分机型 native 解码器会崩，这一版去掉，只用纯文件校验，不碰系统解码器；
 * 2. 全部通过后才用同目录 rename 原子换名（旧文件先退到 .bak），不再逐字节 copyTo，
 *    进程被杀 / 断电也不会留下半截正式文件；任何一步失败都把 .bak 原样换回来；
 * 3. 回调统一切主线程并节流，整个后台任务 catch Throwable，任何异常都不会把 App 带崩；
 * 4. 只持有 applicationContext，更新期间页面旋转 / 退出都不影响，也不会泄漏 Activity。
 */
object VideoLibraryUpdater {
    private const val PREFS = "timer_video_library"
    /**
     * v1.0.0.102：落盘的更新事务记录。
     * 之前 busy 只是内存变量，进程被杀就消失，四段换名又没有落盘标记，
     * 杀在换名中途就会留下「前几段完整版 + 后几段片段」的混合状态，字幕映射也停在旧值。
     * 现在换名前先写这个文件（含字幕映射快照），启动自愈据此整体回滚，保证四段永远一致。
     */
    private const val MARKER = "library_tx.json"
    /** 完整素材至少 4MB；内置 40 秒片段约 1.3MB，进不来。 */
    private const val COMPLETE_MIN_SIZE = 4L * 1024 * 1024
    // v1.0.0.103：把进度 / 阶段状态落到磁盘。rebuildList() 会换掉整行的 View，
    // 之前状态只存在行对象里，一重建就"看不到进度"；现在 Activity 每次都从这份快照恢复。
    private const val KEY_RUNNING = "update_running"
    private const val KEY_STATUS = "update_status"
    private const val KEY_DONE = "update_done"
    private const val KEY_TOTAL = "update_total"
    private const val KEY_INDEX = "update_index"
    private const val KEY_COUNT = "update_count"

    data class UpdateSnapshot(
        val running: Boolean, val status: String, val done: Long,
        val total: Long, val index: Int, val count: Int
    )

    /** 页面重建 / 从后台回来时读取当前更新状态，保证进度行一直在。 */
    fun snapshot(ctx: Context): UpdateSnapshot {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return UpdateSnapshot(
            running = busy.get() && p.getBoolean(KEY_RUNNING, false),
            status = p.getString(KEY_STATUS, "") ?: "",
            done = p.getLong(KEY_DONE, 0L),
            total = p.getLong(KEY_TOTAL, 0L),
            index = p.getInt(KEY_INDEX, 0),
            count = p.getInt(KEY_COUNT, TimerVideoClips.CLIPS.size)
        )
    }

    private fun saveSnapshot(ctx: Context, s: UpdateSnapshot) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
                putBoolean(KEY_RUNNING, s.running)
                putString(KEY_STATUS, s.status)
                putLong(KEY_DONE, s.done)
                putLong(KEY_TOTAL, s.total)
                putInt(KEY_INDEX, s.index)
                putInt(KEY_COUNT, s.count)
            }.apply()
        } catch (_: Throwable) {}
    }

    private val busy = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())
    fun isBusy(): Boolean = busy.get()

    /**
     * v1.0.0.97：启动时自愈。
     * 旧版只要见到 .bak 就无条件回滚，导致「更新成功 → 退出重进 → 完整版又被换回 40 秒片段」。
     * 现在按正式文件的大小判定：已是完整版 (>=4MB) 就绝不回退，只把过期的 .bak 清掉；
     * 只有正式文件缺失 / 不完整时才把 .bak 换回来，且换回成功才删备份，失败留着下次再自愈。
     * 这样既不会退回片段，也不会因为回滚失败把旧素材弄丢。
     */
    fun cleanup(ctx: Context) {
        // v1.0.0.100：这是 v99「更新后仍变片段」的真正根因——
        // v99 把 busy 判断放在了 .bak 回滚之后，而更新换名时 target→.bak 会让正式文件短暂消失，
        // 此刻打开视频页 onCreate 调 cleanup，就把刚换好的完整版当"未完成的备份"回滚成旧片段。
        // 更新进行中整个自愈都必须跳过；成功/失败后 update 自己会删 .bak 和临时文件。
        if (busy.get()) return
        val dir = File(ctx.filesDir, "timer_videos")
        if (!dir.exists()) return
        // v1.0.0.103：上次进程若死在更新中途，磁盘上的 running 标记会残留；
        // 本轮自愈已经把素材/字幕整体回滚，标记必须一并清掉，否则进度行会一直挂着。
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_RUNNING, false).apply()
        } catch (_: Throwable) {}
        val marker = File(dir, MARKER)
        val inTransaction = marker.exists()
        val tx = if (inTransaction) {
            try {
                JSONObject(String(marker.readBytes(), Charsets.UTF_8))
            } catch (_: Throwable) {
                JSONObject()   // 文件损坏也要按「有事务」处理，宁可多回滚一次
            }
        } else null

        // v1.0.0.103：自愈过程同样持锁，避免和正在进行的更新换名互相踩踏
        VideoFileLock.with {
        for (clip in TimerVideoClips.CLIPS) {
            val target = File(dir, clip.asset)
            val bak = File(dir, clip.asset + ".bak")
            if (bak.exists()) {
                if (inTransaction) {
                    // v1.0.0.102：上次进程被杀在换名中途。四段必须整体回滚到更新前，
                    // 绝不能只回滚 .bak 存在的那几段——否则就会留下「部分完整 + 部分片段」。
                    try {
                        if (target.exists()) target.delete()
                        bak.renameTo(target)
                    } catch (_: Throwable) {}
                } else {
                    val targetIsComplete = target.exists() && target.length() >= COMPLETE_MIN_SIZE
                    if (targetIsComplete) {
                        // 完整版已就位：.bak 是过期备份（老版本更新成功后忘了删），清掉，绝不回滚
                        try { bak.delete() } catch (_: Throwable) {}
                    } else {
                        // 正式文件缺失 / 不完整：把备份换回来；只有换回成功才删备份
                        val restored = try {
                            if (target.exists()) target.delete()
                            bak.renameTo(target)
                        } catch (_: Throwable) {
                            false
                        }
                        if (restored) {
                            try { bak.delete() } catch (_: Throwable) {}
                        }
                    }
                }
            }
        }
        if (inTransaction && tx != null) {
            // 字幕映射也要跟着事务一起回滚：完整版素材配 40 秒内置时间轴就是「只有片段」的观感
            try {
                val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                prefs.edit().apply {
                    for (clip in TimerVideoClips.CLIPS) {
                        val old = tx.optString(clip.asset, "")
                        if (old.isEmpty()) remove("subtitle_${clip.asset}")
                        else putString("subtitle_${clip.asset}", old)
                    }
                }.apply()
            } catch (_: Throwable) {}
            try { marker.delete() } catch (_: Throwable) {}
        }
        for (f in dir.listFiles() ?: emptyArray()) {
            val n = f.name
            if (n.endsWith(".download") || n.endsWith(".new") ||
                    n.endsWith(".builtin") || n.endsWith(".tx")) {
                try { f.delete() } catch (_: Throwable) {}
            }
        }
        }
    }

    /** 落盘事务记录：内容就是更新前的字幕映射快照，进程被杀后 cleanup 据此整体回滚。 */
    private fun writeTx(dir: File, snapshot: Map<TimerVideoClips.Clip, String?>) {
        val o = JSONObject()
        o.put("at", System.currentTimeMillis())
        for ((clip, v) in snapshot) o.put(clip.asset, v ?: "")
        val tmp = File(dir, MARKER + ".tx")
        FileOutputStream(tmp).use {
            it.write(o.toString().toByteArray(Charsets.UTF_8))
        }
        if (!tmp.renameTo(File(dir, MARKER))) throw IOException("无法写入更新事务记录")
    }

    fun lastUpdated(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("updated_at", 0L)

    /**
     * v1.0.0.100：不依赖 Content-Length 的完整性兜底校验。
     * 真机运营商 / 代理常改写响应头或分块传输，导致 GET 声明长度与实际字节对不上，
     * 旧逻辑一见长度不符就整轮放弃——这就是「无法联网更新素材」的另一根因。
     * 这里只读文件头尾的 MP4 box 魔数（ftyp 开头、尾部能找到 moov），纯字节检查，
     * 不调用 MediaMetadataRetriever / 系统解码器（那种在部分机型会 native 崩溃）。
     */
    private fun be32(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0xFF) shl 24) or ((b[p + 1].toLong() and 0xFF) shl 16) or
        ((b[p + 2].toLong() and 0xFF) shl 8) or (b[p + 3].toLong() and 0xFF)

    private fun be64(b: ByteArray, p: Int): Long {
        var v = 0L
        for (i in 0..7) v = (v shl 8) or (b[p + i].toLong() and 0xFF)
        return v
    }

    /**
     * v1.0.0.103 重写：旧版只扫文件尾 2MB 找 moov，而四条 CDN 素材里有三条是
     * faststart（moov 在开头 36 字节处），尾部根本没有 moov —— 只要真机代理改写
     * Content-Length 让长度校验失效，结构校验就必然失败，表现就是「无法联网更新」。
     * 现在从文件头逐个走 MP4 box：faststart 文件必须能一路走到 EOF 且同时见到 moov/mdat；
     * 非 faststart 文件则到 mdat 后扫尾 2MB，并要求 moov box 尺寸正好贴住 EOF。
     * 半截文件在任何一条路径上都会被 box 尺寸挡掉，不再误判为完整版。
     */
    private fun looksLikeCompleteMp4(f: File): Boolean {
        if (!f.exists() || f.length() < COMPLETE_MIN_SIZE) return false
        return try {
            val len = f.length()
            FileInputStream(f).use { ins ->
                val head = ByteArray(256 * 1024)
                val hn = ins.read(head)
                if (hn < 12) return false
                if (!(head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
                                head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte())) return false
                var pos = 0
                var sawMoov = false
                var sawMdat = false
                var mdatEnd = 0L
                while (pos + 8 <= hn) {
                    var size = be32(head, pos)
                    var hdr = 8
                    if (size == 1L) {
                        if (pos + 16 > hn) break
                        size = be64(head, pos + 8)
                        hdr = 16
                    } else if (size == 0L) break
                    // 声明的 box 超出实际文件长度 = 下载被截断，直接判不完整
                    if (size < hdr || size > Int.MAX_VALUE || size > len - pos) break
                    val type = String(head, pos + 4, 4, Charsets.US_ASCII)
                    if (type == "moov") sawMoov = true
                    if (type == "mdat") {
                        sawMdat = true
                        mdatEnd = pos + size
                    }
                    pos += size.toInt()
                    // faststart：moov 在前、mdat 是最后一个 box 且刚好到 EOF
                    if (sawMoov && sawMdat && pos.toLong() == len) return true
                    if (sawMdat) break   // moov 在尾部，转去尾扫
                }
                if (!sawMdat) return false
                val tailLen = minOf(len, 2L * 1024 * 1024)
                val tail = ByteArray(tailLen.toInt())
                ins.channel.position(len - tailLen)
                var n = 0
                while (n < tail.size) {
                    val r = ins.read(tail, n, tail.size - n)
                    if (r < 0) break
                    n += r
                }
                for (i in 4..n - 4) {
                    if (tail[i] == 'm'.code.toByte() && tail[i + 1] == 'o'.code.toByte() &&
                            tail[i + 2] == 'o'.code.toByte() && tail[i + 3] == 'v'.code.toByte()) {
                        val size = be32(tail, i - 4)
                        val start = len - tailLen + i - 4
                        // 必须接在 mdat 之后，且 box 末端正好是 EOF
                        if (size >= 8 && start >= mdatEnd - 8 && start + size == len) return true
                    }
                }
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** done / total 是累计字节数，index / count 是当前第几段 / 共几段。回调已切回主线程。 */
    fun update(
        ctx: Context,
        onProgress: (done: Long, total: Long, index: Int, count: Int) -> Unit,
        onDone: (ok: Boolean, message: String) -> Unit,
        /** v1.0.0.102：阶段状态（连接中 / 校验中 / 换名中…），让进度行永远有话说。 */
        onStatus: (String) -> Unit = { _ -> }
    ) {
        if (!busy.compareAndSet(false, true)) {
            main.post { onDone(false, "正在更新中，请稍候") }
            return
        }
        // 只留应用上下文：更新期间页面退出 / 旋转都不会持有 Activity，也不会内存泄漏
        val app = ctx.applicationContext
        // v1.0.0.103：阶段状态落盘。列表一重建就能从快照恢复，进度行不会再"中途消失"。
        var snap = UpdateSnapshot(
            true, "正在连接素材服务器…", 0L, 0L, 0, TimerVideoClips.CLIPS.size
        )
        saveSnapshot(app, snap)
        fun status(s: String) {
            snap = snap.copy(status = s)
            saveSnapshot(app, snap)
            main.post { onStatus(s) }
        }
        Thread {
            var resultOk = false
            var resultMsg = "更新未完成，已保留原来的完整素材，请重试"
            val clips = TimerVideoClips.CLIPS
            val dir = File(app.filesDir, "timer_videos")
            val temps = arrayOfNulls<File>(clips.size)
            val swapped = BooleanArray(clips.size)
            // v1.0.0.99：更新前快照字幕映射。失败时精确恢复到更新前的状态，
            // 而不是一律删光——原逻辑把已是完整版的映射也清掉，导致完整素材配 40 秒内置字幕，
            // 观感就是「更新完只有片段」。
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val mapSnapshot = clips.associateWith { clip -> prefs.getString("subtitle_${clip.asset}", null) }
            try {
                if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建视频目录")
                // v1.0.0.102：先落盘事务记录。进程在换名中途被杀时，下次启动 cleanup 会
                // 按这份快照把四段素材和字幕映射一起回滚，绝不留混合状态。
                writeTx(dir, mapSnapshot)
                status("正在连接素材服务器…")
                // v1.0.0.100：这里不再调 cleanup——busy 已置位，cleanup 会直接跳过；
                // 启动自愈由播放页 onCreate 的 cleanup 负责，本轮的 .bak/.new 由 finally 清理。
                // 每次更新把几条直链重新洗牌后落到固定文件名，素材组合会跟着变
                val urls = clips.map { it.url }.shuffled()
                // v1.0.0.103：彻底去掉 HEAD 预探测。
                // 真机运营商拦 HEAD 时，4 段各卡 6 秒 = 24 秒进度条纹丝不动，
                // 这正是「看不到更新进度」和「中途自动退出更新状态」的直接来源。
                // 完整性现在由 GET 自身长度 + MP4 box 链共同判定，不再需要 HEAD；
                // 总量先用每段 12MB 的估值，下载中按 GET 声明长度逐步修正。
                val sizes = LongArray(clips.size) { -1L }
                var total = 12L * 1024 * 1024 * clips.size.toLong()
                var done = 0L
                var lastReport = 0L
                // 进度也在后台节流，避免 64KB 一次回调把主线程队列塞满
                fun report(index: Int, force: Boolean) {
                    val now = System.currentTimeMillis()
                    if (force || now - lastReport >= 80L) {
                        lastReport = now
                        val d = done
                        val t = total
                        snap = snap.copy(done = d, total = t, index = index)
                        saveSnapshot(app, snap)
                        main.post { onProgress(d, t, index, clips.size) }
                    }
                }
                var allComplete = true
                for (i in clips.indices) {
                    status("正在下载第 ${i + 1}/${clips.size} 段…")
                    val tmp = File(dir, clips[i].asset + ".download")
                    temps[i] = tmp
                    val before = done
                    var ok = false
                    // 弱网 / CDN 抖动常见，每段最多试两次；只按字节长度判定，不调用系统解码器
                    for (attempt in 0..1) {
                        done = before
                        if (tmp.exists()) tmp.delete()
                        try {
                            // v1.0.0.102：连接 / 读取超时收紧到 12s / 20s，
                            // 最长一轮约 4 分钟而不是 7 分钟，且每段都有阶段状态可见。
                            val conn = URL(urls[i]).openConnection() as HttpURLConnection
                            conn.connectTimeout = 12000
                            conn.readTimeout = 20000
                            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                            // v1.0.0.99：优先用 GET 自身声明的长度做完整性校验。
                            // 真实下载 CDN 必带 Content-Length 且与实下字节一致；中途断流时 size 会偏小，
                            // 一眼就能判出来。不再依赖可能被真机网络拦截的 HEAD。
                            val getLen = try { conn.contentLength.toLong() } catch (_: Throwable) { -1L }
                            conn.inputStream.use { input ->
                                FileOutputStream(tmp).use { out ->
                                    val buf = ByteArray(128 * 1024)
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        done += n
                                        report(i + 1, false)
                                    }
                                }
                            }
                            conn.disconnect()
                            val size = tmp.length()
                            // v1.0.0.99：放行依据改为「GET 自身声明长度」，HEAD 只作备用。
                            // 优先顺序：GET 长度 > HEAD 长度。两者都拿不到时才用 >=6MB 兜底
                            // （内置 40 秒片段约 1.3MB，四条完整素材 8~26MB，6MB 足以区分）。
                            // 只要拿到长度，就要求实下字节与它一致（4KB 容差），半截一律挡掉。
                            val want = if (getLen > 0) getLen else sizes[i]
                            // v1.0.0.100：长度校验与 MP4 结构校验两条路，任一通过即放行。
                            // 长度对不上（真机代理改写响应头 / 分块）时，只要文件 >=4MB 且
                            // 头是 ftyp、尾部有 moov（真完整 MP4 的特征），照样算完整——
                            // 这样「无法联网更新」不再被响应头问题卡死，半截文件仍被结构校验挡掉。
                            val lenOk = want > 0 && size >= COMPLETE_MIN_SIZE &&
                                    kotlin.math.abs(size - want) <= 4096L
                            ok = lenOk || looksLikeCompleteMp4(tmp)
                            // 拿到 GET 声明长度就把这一段的总量估值换成实测值，百分比越刷越准
                            if (ok && getLen > 0) {
                                total = total - 12L * 1024 * 1024 + getLen
                                if (total < done) total = done
                            }
                        } catch (_: Throwable) {
                            ok = false
                        }
                        if (ok) break
                    }
                    if (!ok) allComplete = false
                    report(i + 1, true)
                    status(if (ok) "第 ${i + 1}/${clips.size} 段下载完成，正在校验…"
                           else "第 ${i + 1}/${clips.size} 段下载失败，正在重试…")
                    if (!allComplete) break
                }
                if (allComplete && temps.all { it != null && it.exists() }) {
                    status("四段素材齐全，正在替换…")
                    // 原子换名：旧文件先退到 .bak，新文件再改名就位；
                    // 不用 copyTo，进程被杀也不会把正式文件写成半截。
                    // v1.0.0.103：换名全过程持文件锁，播放页的 setVideoPath / assets 复制
                    // 绝不会撞上这段窗口，消除「正在准备视频…」和退出时的 native 崩溃竞态。
                    VideoFileLock.with {
                        for (i in clips.indices) {
                            val target = File(dir, clips[i].asset)
                            val bak = File(dir, clips[i].asset + ".bak")
                            val next = File(dir, clips[i].asset + ".new")
                            if (bak.exists()) bak.delete()
                            if (target.exists() && !target.renameTo(bak)) throw IOException("备份旧素材失败")
                            if (!temps[i]!!.renameTo(next)) throw IOException("准备新素材失败")
                            if (!next.renameTo(target)) throw IOException("替换素材失败")
                            swapped[i] = true
                        }
                    }
                    // 全部换完才改字幕映射，视频和字幕不会错位
                    for (i in clips.indices) {
                        TimerVideoSubtitles.rememberAsset(app, clips[i].asset, urls[i])
                    }
                    prefs.edit().putLong("updated_at", System.currentTimeMillis()).apply()
                    // v1.0.0.102：顺序很关键——先撤事务记录，再删 .bak。
                    // 反过来杀在两步之间：新文件已就位、.bak 已删，但残留的事务记录会让
                    // 下次 cleanup 把字幕映射回滚成旧的，又是「只有片段」的观感。
                    try { File(dir, MARKER).delete() } catch (_: Throwable) {}
                    for (clip in clips) {
                        try { File(dir, clip.asset + ".bak").delete() } catch (_: Throwable) {}
                    }
                    status("更新完成")
                    resultOk = true
                    resultMsg = "视频素材已更新为完整版，下次点开就是新素材"
                }
            } catch (_: Throwable) {
                resultMsg = "更新失败，已保留原来的完整素材，请重试"
            } finally {
                // v1.0.0.99：失败时把字幕映射恢复到更新前的快照。
                // 只有真正换过名（swapped）才可能动过映射；没换名就一个字节都不碰，
                // 更不能把完整版已有的映射删成 40 秒内置那套。
                if (!resultOk && swapped.any { it }) {
                    prefs.edit().apply {
                        for (clip in clips) {
                            val old = mapSnapshot[clip]
                            if (old == null) remove("subtitle_${clip.asset}")
                            else putString("subtitle_${clip.asset}", old)
                        }
                    }.apply()
                }
                for (i in clips.indices) {
                    val target = File(dir, clips[i].asset)
                    val bak = File(dir, clips[i].asset + ".bak")
                    if (swapped[i]) {
                        val restored = try {
                            if (target.exists()) target.delete()
                            bak.exists() && bak.renameTo(target)
                        } catch (_: Throwable) {
                            false
                        }
                        // 只有换回成功才删备份；换回失败就留着 .bak 让下次 cleanup 接着自愈
                        if (restored) {
                            try { bak.delete() } catch (_: Throwable) {}
                        }
                    }
                    temps[i]?.let { if (it.exists()) it.delete() }
                    File(dir, clips[i].asset + ".new").let { if (it.exists()) it.delete() }
                }
                // 失败也要撤事务记录：文件与映射都已恢复，不能让下次启动再回滚一遍
                if (!resultOk) {
                    try { File(dir, MARKER).delete() } catch (_: Throwable) {}
                    status("更新未完成，已保留原素材")
                }
                busy.set(false)
                saveSnapshot(app, snap.copy(running = false, status = ""))
            }
            main.post { onDone(resultOk, resultMsg) }
        }.apply {
            isDaemon = true
            start()
        }
    }
}

/**
 * 计时器卡片的「视频」按钮打开这一页：随机相声 / 小品播到**计时器结束**为止（v1.0.0.89）。
 *
 * 无加载的关键：视频随 APK 一起装到手机里，点开只是把几 MB 的文件从 assets 复制到私有目录
 * （纯本地 I/O，毫秒级），随后 VideoView 播的就是本地文件，全程不碰网络。
 * 素材池按连续 24 小时组织，一段放完随机接下一段，满一轮重新打乱；计时器超过 24 小时继续循环到点。
 * 卡片上的「联网」按钮可以从网络重新更新素材（见 VideoLibraryUpdater），更新完仍走本地播放。
 * 字幕：每段视频从真实语音识别出的时间轴逐字高亮，字幕与口型对齐，视频自带字幕时作补充。
 * 左上角 100ms 刷新「已播 / 总时长」，快退 / 暂停 / 快进 / 倍速在底部控制条。
 */
class VideoTimerActivity : Activity() {

    companion object {
        /** v1.0.0.89：素材池按 24 小时一轮循环；播放结束时刻仍以计时器剩余时间为准。 */
        const val MATERIAL_CYCLE_MS = 24L * 60L * 60L * 1000L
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

    private data class Ready(
        val clip: TimerVideoClips.Clip,
        val file: File,
        val cues: List<TimerVideoSubtitles.Cue>
    )

    private val handler = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    // v1.0.0.92：退出时先置位，挡住 VideoView 的 prepared / error / completion 回调，
    // 避免它们落在已 stopPlayback 的 MediaPlayer 上触发 native 崩溃
    private val destroyed = AtomicBoolean(false)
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
    private var currentCues: List<TimerVideoSubtitles.Cue> = emptyList()
    private var resumeUrl: String? = null
    private var resumePos = 0
    private var pendingSeek = 0
    private var reachedEnd = false
    private var lastSubtitleKey = ""
    // v1.0.0.97：只在 tick（播放器存活时）缓存播放位置，退出路径只读它，
    // 绝不在 onDestroy / onPause 里碰 videoView.currentPosition 去触发已释放播放器的 native 崩溃
    private var lastKnownPosition = 0

    private val tick = object : Runnable {
        override fun run() {
            if (destroyed.get() || isFinishing || isDestroyed) return
            val left = endAt - System.currentTimeMillis()
            if (left <= 0) {
                reachedEnd = true
                clearSaved(this@VideoTimerActivity, timerId)
                finish()
                return
            }
            val played = (totalMillis - left).coerceIn(0L, totalMillis)
            progressTv.text = "${clock(played)} / ${clock(totalMillis)}"
            // 播放器存活时顺手缓存位置，供退出时续播使用，避免退出路径再读播放器
            lastKnownPosition = try { videoView.currentPosition } catch (_: Throwable) { lastKnownPosition }
            updateSubtitle()
            // 100ms 一刷：2 倍速时也能把每个字的点亮时机跟住语音
            handler.postDelayed(this, 100L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // v1.0.0.91：若上次更新中途被杀进程，先把 .bak 旧素材换回来并清掉临时文件
        VideoLibraryUpdater.cleanup(applicationContext)
        val now = System.currentTimeMillis()
        timerTitle = intent.getStringExtra(EXTRA_TITLE) ?: "计时器"
        timerId = intent.getStringExtra(EXTRA_ID) ?: ""
        val resuming = intent.getBooleanExtra(EXTRA_RESUME, false)
        val st = if (resuming) savedState(this, timerId) else null
        resumeUrl = st?.optString("url")
        resumePos = st?.optInt("pos", 0) ?: 0
        // v1.0.0.89：播放到计时器结束时刻为止；24 小时只是素材循环池的编排长度。
        // 优先用计时器的结束时刻，旧版续播记录里的固定 24 小时会话只作兜底。
        val timerEnd = intent.getLongExtra(EXTRA_END_AT, 0L)
        val savedEnd = st?.optLong("videoEndAt", 0L) ?: 0L
        endAt = when {
            timerEnd > now -> timerEnd
            resuming && savedEnd > now -> savedEnd
            else -> now + MATERIAL_CYCLE_MS
        }
        totalMillis = endAt - now
        useYmd = totalMillis > MATERIAL_CYCLE_MS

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
            if (destroyed.get() || isFinishing) return@setOnClickListener
            try {
                val p = videoView.currentPosition - 15000
                videoView.seekTo(p.coerceAtLeast(0))
            } catch (_: Throwable) {}
        }
        findViewById<Button>(R.id.timerVideoForward).setOnClickListener {
            if (destroyed.get() || isFinishing) return@setOnClickListener
            try {
                val p = videoView.currentPosition + 15000
                val d = videoView.duration
                if (d > 0 && p >= d - 1000) playNext()
                else videoView.seekTo(p)
            } catch (_: Throwable) {}
        }
        playPauseBtn.setOnClickListener {
            if (destroyed.get() || isFinishing) return@setOnClickListener
            try {
                if (videoView.isPlaying) {
                    videoView.pause()
                    userPaused = true
                    playPauseBtn.text = "继续"
                } else {
                    videoView.start()
                    userPaused = false
                    playPauseBtn.text = "暂停"
                }
            } catch (_: Throwable) {}
        }
        speedBtn.setOnClickListener {
            if (destroyed.get() || isFinishing) return@setOnClickListener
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
            if (destroyed.get() || isFinishing) return@setOnPreparedListener
            try {
                mediaPlayer = mp
                mp.setVolume(1f, 1f)
                applySpeed()
                emptyQueueRetries = 0
                loadingTv.visibility = View.GONE
                everPlayed = true
                // 选「继续播放」时从上次的秒数接上，只接一次
                if (pendingSeek > 0) {
                    try {
                        videoView.seekTo(pendingSeek)
                    } catch (_: Throwable) {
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
            } catch (_: Throwable) {
                // 退出过程中 prepared 才到达：直接丢弃，绝不让异常冲出回调
            }
        }
        videoView.setOnCompletionListener {
            if (destroyed.get() || isFinishing) return@setOnCompletionListener
            try { playNext() } catch (_: Throwable) {}
        }
        videoView.setOnErrorListener { _, _, _ ->
            if (destroyed.get() || isFinishing) return@setOnErrorListener true
            try {
                if (!everPlayed) {
                    loadingTv.visibility = View.VISIBLE
                    loadingTv.text = "视频暂时放不了，正在换下一段…"
                }
                playNext()
            } catch (_: Throwable) {}
            true
        }

        // 选「播放新视频」时优先避开刚看过的那段，免得像是没换
        val exclude = if (intent.getBooleanExtra(EXTRA_RESUME, false)) null else lastUrl(this, timerId)
        startLocalSequence(exclude)
        handler.postDelayed(tick, 100L)
    }

    /** 倍速用 MediaPlayer 的 playbackParams，minSdk 26 原生支持，不引三方播放器。 */
    private fun applySpeed() {
        // v1.0.0.97：销毁时先把 mediaPlayer 置空、摘掉回调，挡住退出后的倍速调用落到已释放播放器
        if (destroyed.get() || isFinishing) return
        try {
            mediaPlayer?.let { mp -> mp.playbackParams = mp.playbackParams.setSpeed(speed) }
        } catch (_: Throwable) {
        }
    }

    /**
     * v1.0.0.89：字幕取自视频真实语音的识别时间轴。
     * 按播放位置找到当前句，句内按字数把时间分给每个字，已说出的字点青色、未说出的白色，
     * 逐字跟着语音 / 口型走；句间停顿保留上一句，不闪空。
     */
    private fun updateSubtitle() {
        // v1.0.0.99：退出过程中 isFinishing/isDestroyed 可能已置位而 destroyed 还没轮到，
        // 这里一并挡住；读播放器位置的异常统一兜 Throwable，避免 native 侧报错冲出回调。
        if (destroyed.get() || isFinishing || isDestroyed || currentClip == null) return
        val cues = currentCues
        if (cues.isEmpty()) return
        val pos = try { videoView.currentPosition } catch (_: Throwable) { lastKnownPosition }
        if (pos < cues.first().start) {
            // 开场还没说话：先不显示，免得字幕早于口型
            subtitleTv.visibility = View.GONE
            lastSubtitleKey = ""
            return
        }
        var found = 0
        for (i in cues.indices) {
            if (pos >= cues[i].start) found = i else break
        }
        val cue = cues[found]
        // 100ms 一刷，只有「当前句 + 当前字」变了才重建 Spannable
        val key = "${cue.start}|${spokenIndex(cue, pos)}"
        if (key != lastSubtitleKey) {
            lastSubtitleKey = key
            subtitleTv.text = highlighted(cue, pos)
        }
        subtitleTv.visibility = View.VISIBLE
    }

    /** 当前句里已经念到第几个字（不含标点），用于判断字幕是否需要重绘。 */
    private fun spokenIndex(cue: TimerVideoSubtitles.Cue, pos: Int): Int {
        val chars = cue.text.indices.filter { isSpokenChar(cue.text[it]) }
        if (chars.isEmpty()) return 0
        val per = ((cue.end - cue.start) / chars.size).coerceAtLeast(1)
        return ((pos - cue.start) / per).coerceIn(0, chars.size)
    }

    /** 句内逐字高亮：说过的青色，没说到的白色，标点跟着走。 */
    private fun highlighted(cue: TimerVideoSubtitles.Cue, pos: Int): SpannableString {
        val text = cue.text
        val span = SpannableString(text)
        val chars = text.indices.filter { isSpokenChar(text[it]) }
        if (chars.isEmpty()) return span
        val per = ((cue.end - cue.start) / chars.size).coerceAtLeast(1)
        val said = 0xFF00FFFF.toInt()
        val unsaid = 0xFFFFFFFF.toInt()
        for ((i, index) in chars.withIndex()) {
            val color = if (pos >= cue.start + i * per) said else unsaid
            span.setSpan(
                ForegroundColorSpan(color), index, index + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return span
    }

    private fun isSpokenChar(ch: Char): Boolean = ch !in "，。？！、；：,.?!~… "

    /**
     * 把 APK 内置的 4 段视频一次性复制到私有目录（已复制过的直接跳过），
     * 然后按随机顺序排一段队列边播边取；放完一轮重新打乱。
     * 全程只有本地文件 I/O，不联网、无下载。
     */
    private fun startLocalSequence(excludeUrl: String?) {
        val ctx = this
        prepThread = Thread {
            // v1.0.0.102：整段必须兜住 Throwable。onDestroy 会 interrupt 本线程，
            // 若此时正卡在 queue.put()，抛出的 InterruptedException 属于未捕获异常，
            // Android 对任何线程的未捕获异常都会杀进程——「退出视频 APP 闪退」就是这条路径。
            try {
                // 先按顺序把 4 段都准备到本地，几 MB 文件复制是毫秒级。
                // v1.0.0.102：更新进行中已有本地文件的那段照常可用（copyAssetIfNeeded 先查文件），
                // 只有真正缺文件的段才等更新结束，最多等 120 秒无进展，
                // 期间显示「视频素材正在更新，正在准备…」，不再干巴巴卡在「正在准备视频…」。
                val local = mutableListOf<Ready>()
                var prepWait = 0
                while (local.size < TimerVideoClips.CLIPS.size && prepWait < 240 && !cancelled.get()) {
                    var added = 0
                    for (clip in TimerVideoClips.CLIPS) {
                        if (cancelled.get()) break
                        if (local.any { it.clip.asset == clip.asset }) continue
                        val f = copyAssetIfNeeded(clip) ?: continue
                        if (f.length() > 1024L) {
                            // 完整素材更新过就用完整时间轴，否则用内置 40 秒那套
                            local.add(Ready(clip, f, TimerVideoSubtitles.cuesFor(ctx, clip.asset)))
                            added++
                        }
                    }
                    if (added == 0) {
                        prepWait++
                        if (prepWait == 1) {
                            handler.post {
                                if (!destroyed.get() && !isFinishing && !isDestroyed) {
                                    loadingTv.text = "视频素材正在更新，正在准备…"
                                }
                            }
                        }
                        try { Thread.sleep(500L) } catch (_: InterruptedException) { break }
                    } else {
                        prepWait = 0
                    }
                }
                if (local.isEmpty()) {
                    handler.post {
                        if (!destroyed.get() && !isFinishing && !isDestroyed) {
                            loadingTv.visibility = View.VISIBLE
                            loadingTv.text = "视频素材暂不可用，请稍后重试"
                        }
                    }
                    return@Thread
                }
                localPool = local.toList()

                // v1.0.0.102：用可中断的 offer 代替 put，退出时 interrupt 不会抛未捕获异常
                fun enqueue(item: Ready): Boolean = try {
                    queue.offer(item, 300L, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    false
                }

                var first = true
                // 只有首轮需要避开刚看过的那段；后续轮次正常随机
                var avoid = excludeUrl
                val initial: Ready? = if (!resumeUrl.isNullOrBlank()) {
                    local.find { it.clip.asset == resumeUrl }
                } else null

                if (initial != null && enqueue(initial)) {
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
                        if (cancelled.get() || !enqueue(item)) break
                        if (first) {
                            first = false
                            handler.post { playNext() }
                        }
                    }
                    avoid = null
                }
            } catch (_: Throwable) {
                // 退出过程中 interrupt / 播放器释放引发的异常一律吞掉，绝不让线程带着异常结束
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    // 本地待播队列：只放内置文件，最多 2 段，切换不用等 I/O
    private val queue = java.util.concurrent.LinkedBlockingQueue<Ready>(4)
    // v1.0.0.102：记住已准备好的素材，换名窗口导致 setVideoPath 失败时可重试，
    // 不让播放器停在「正在准备视频…」
    private var localPool: List<Ready> = emptyList()
    private var emptyQueueRetries = 0

    /**
     * 从 assets 复制到 filesDir；目标文件已存在且完整就直接用，不再重复复制。
     * v1.0.0.100：这是「更新后变片段」的另一半根因——v99 只给 cleanup 加了 busy 判断，
     * 这里却没有。更新换名时 target 被暂时改名成 .bak，播放页 prepThread 若此刻进来，
     * 看到 target 不存在就从 assets 复制 40 秒内置片段过去，把正在换上的完整版覆盖掉。
     * 现在：① 更新进行中一律不复制（返回 null，本段不加入队列，下轮再来）；
     * ② 目标已是完整版（>=4MB）直接用；③ 复制写到临时文件再原子改名，不留半截正式文件。
     */
    private fun copyAssetIfNeeded(clip: TimerVideoClips.Clip): File? = VideoFileLock.with {
        val dir = File(filesDir, "timer_videos")
        if (!dir.exists() && !dir.mkdirs()) return@with null
        val target = File(dir, clip.asset)
        // v1.0.0.102：关键顺序——先看本地已有文件，再看 busy。
        // 旧版一进来就判 busy 返回 null，更新期间哪怕四段素材都在磁盘上，
        // 播放页也一段都拿不到，一直卡在「正在准备视频…」，看起来就是播放失败。
        if (target.exists() && target.length() > 1024L) return@with target
        if (VideoLibraryUpdater.isBusy()) return@with null
        val tmp = File(dir, clip.asset + ".builtin")
        try {
            if (tmp.exists()) tmp.delete()
            assets.open("timer_videos/${clip.asset}").use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (cancelled.get() || VideoLibraryUpdater.isBusy()) return@with null
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!tmp.renameTo(target)) {
                // 更新线程刚好把完整版换上来了：以现存的正式文件为准
                if (target.exists() && target.length() > 1024L) target else null
            } else if (target.length() > 1024L) target else null
        } catch (_: Throwable) {
            null
        }
    }

    /** 一段放完就取下一段；下一段还没准备好时把当前这段从头再放，中间不留黑屏。 */
    private fun playNext() {
        if (destroyed.get() || isFinishing || isDestroyed || cancelled.get()) return
        val next = queue.poll()
        if (next == null) {
            // v1.0.0.102：队列空且播放器还没起来时，重新塞一段已准备好的素材再试，
            // 不能让 onError 之后一路 poll 空队列，最后卡在「正在准备视频…」。
            if (emptyQueueRetries < 3) {
                emptyQueueRetries++
                val fallback = localPool.firstOrNull { it.file.exists() }
                if (fallback != null) queue.offer(fallback)
                handler.postDelayed({
                    if (!destroyed.get() && !isFinishing && !isDestroyed) playNext()
                }, 400L)
            } else {
                handler.post {
                    if (!destroyed.get() && !isFinishing && !isDestroyed) {
                        loadingTv.visibility = View.VISIBLE
                        loadingTv.text = "视频暂时放不了，点返回后重试"
                    }
                }
            }
            return
        }
        emptyQueueRetries = 0
        currentClip = next.clip
        currentCues = next.cues
        titleTv.text = "$timerTitle · ${next.clip.title}（逐字中文字幕）"
        lastSubtitleKey = ""
        subtitleTv.visibility = View.GONE
        subtitleTv.text = ""
        // 只有续播那一段需要从上次的位置接着放，之后切段都从头开始
        pendingSeek = if (next.clip.asset == resumeUrl && resumePos > 0) {
            val p = resumePos
            resumeUrl = null
            resumePos = 0
            p
        } else 0
        try {
            // v1.0.0.103：取路径 + 交给 MediaPlayer 打开必须在同一把锁内完成，
            // 否则更新线程刚好把文件改名，播放器就会打开一个不存在的路径。
            VideoFileLock.with {
                // 更新换名窗口里旧 File 对象可能已不存在，重新按文件名取当前实际文件
                val path = if (next.file.exists()) next.file.absolutePath else {
                    val fresh = File(filesDir, "timer_videos/${next.clip.asset}")
                    if (fresh.exists() && fresh.length() > 1024L) fresh.absolutePath
                    else next.file.absolutePath
                }
                videoView.setVideoPath(path)
            }
        } catch (_: Throwable) {
            // 文件正被换名：这段放回队尾稍后重试，绝不让画面停在「正在准备视频…」
            try { queue.offer(next) } catch (_: Throwable) {}
            handler.postDelayed({
                if (!destroyed.get() && !isFinishing && !isDestroyed) playNext()
            }, 400L)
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
        // v1.0.0.97：只读缓存位置，退出时不碰已释放 / 正在释放的播放器
        val pos = lastKnownPosition
        if (pos <= 0) return
        try {
            val state = JSONObject().apply {
                // v1.0.0.87：视频改为内置，续播记录按 asset 名走
                put("url", clip.asset)
                put("pos", pos)
                // v1.0.0.89：视频播到计时器结束时刻，续播沿用同一结束时刻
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
        if (destroyed.getAndSet(true)) {
            super.onDestroy()
            return
        }
        // v1.0.0.103：整个退出路径兜住 Throwable。
        // 之前每一小步各自 catch，但 clearFlags / super.onDestroy 等仍可能抛异常冲出生命周期；
        // 只要有任何异常从 onDestroy 逃逸，Android 就把整个进程杀掉——这就是反复修不掉的「退出闪退」。
        try {
            handler.removeCallbacks(tick)
            // 一并撤掉 playNext 的延迟重试，退出后不再有回调摸播放器
            handler.removeCallbacksAndMessages(null)
            cancelled.set(true)
            if (::videoView.isInitialized) {
                try {
                    videoView.setOnPreparedListener(null)
                    videoView.setOnErrorListener(null)
                    videoView.setOnCompletionListener(null)
                } catch (_: Throwable) {}
            }
            // 先把引用摘掉：applySpeed / prepared 回调即便排队也拿不到播放器了
            val mp = mediaPlayer
            mediaPlayer = null
            try {
                mp?.setOnPreparedListener(null)
                mp?.setOnCompletionListener(null)
                mp?.setOnErrorListener(null)
            } catch (_: Throwable) {}
            saveProgress()
            prepThread?.interrupt()
            if (::videoView.isInitialized) {
                // 先 pause 让 MediaPlayer 从解码态降下来再 stopPlayback
                try { videoView.pause() } catch (_: Throwable) {}
                try { videoView.stopPlayback() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
            // 退出途中的任何异常一律吞掉，绝不让生命周期方法带着异常返回
        } finally {
            try { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } catch (_: Throwable) {}
            super.onDestroy()
        }
    }
}
