package com.baigao.countdown

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 更新提示页（v1.0.0.25 新增）。
 *
 * 为什么要单独开一个页面，而不用对话框：
 * 一批「跳过开屏广告 / 弹窗拦截 / 广告过滤」工具靠无障碍服务盯 Dialog 窗口，
 * 「一打开 App 就弹出」的对话框尤其容易被判成开屏广告，直接替用户点掉 ——
 * 表现出来就是「更新提示从来没出现过」。
 *
 * 这里用一个**普通的 Activity**：窗口背景半透明、只画中间那张玻璃卡片
 * （与原来的对话框同一套布局，外观完全一样），不再属于 Dialog 窗口，
 * 那些工具也就无从下手。下载进度同样显示在这张卡片上，不再另弹对话框。
 */
class UpdateActivity : Activity() {

    private val canceled = AtomicBoolean(false)
    private lateinit var card: UpdateManager.StyledCard
    /** 当前更新信息：HEAD 探测到大小后会换成带 apkSize 的那份，按钮点下去带着真实大小。 */
    private lateinit var currentInfo: UpdateManager.UpdateInfo
    private var downloadStarted = false
    private val handler = Handler(Looper.getMainLooper())
    // v1.0.0.123：「这次先忽略」是提示态专属按钮，进下载态必须一起收掉，
    // 否则更新提示页下载时残留两个按钮，与「关于」页下载框（单一「取消下载」）样式不一致。
    private var ignoreBtn: Button? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val info = UpdateManager.infoFromIntent(intent)
        if (info == null) {
            finish()
            return
        }

        currentInfo = info
        val dm = resources.displayMetrics
        val root = FrameLayout(this)
        root.setBackgroundColor(DIM)
        // v1.0.0.110：点框外不再关闭提示页 —— 避免误触把更新提示关掉。
        // 关闭只走明确的按钮：提示页「等会儿再说 / 这次先忽略 / 马上更新」，
        // 下载页「取消下载」。卡片本身仍吃掉点击，不往下穿透。

        val sizeText = UpdateManager.sizeLabel(info.apkSize)
        card = UpdateManager.buildStyledCard(
            activity = this,
            title = if (info.num <= UpdateManager.versionToNumber(UpdateManager.currentVersionName(this)))
                "重新安装 v${info.name}" else "发现新版本啦 v${info.name}",
            // v1.0.0.93：按钮上直接写明 APK 总大小，不用点进去才看到
            positiveText = if (info.apkSize > 0) "马上更新（$sizeText）" else "马上更新",
            negativeText = "等会儿再说",
            onPositive = { startDownload(currentInfo) },
            onNegative = { finish() }
        ) { host -> UpdateManager.fillUpdateContent(this, host, info) }

        // 「忽略更新」：点一下把这次提示当成「已是最新版本」处理，但**不**永久忽略——
        // 下次手动「检查更新」会重新拉取远程版本，依旧会发现新版本并再次弹出提示框。
        val btnRow = card.negative.parent as LinearLayout
        val ignore = Button(this).apply {
            text = "这次先忽略"
            textSize = 15f
            setTextColor(card.negative.currentTextColor)
            background = card.negative.background
            setTypeface(card.negative.typeface, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            lp.marginStart = (12 * resources.displayMetrics.density).toInt()
            layoutParams = lp
            setOnClickListener {
                UpdateManager.setIgnored(info.name)
                finish()
            }
        }
        ignoreBtn = ignore
        btnRow.addView(ignore, 1)  // 插在「稍后再说」与「立即更新」之间

        // 卡片自己吃掉点击，别穿透到空白处把页面关掉
        card.root.isClickable = true
        root.addView(
            card.root,
            FrameLayout.LayoutParams(
                (dm.widthPixels * 0.92).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER }
        )
        setContentView(root)

        // v1.0.0.95：老版本 update.json 没带 apkSize 时，页面打开就后台问一次服务器，
        // 把「大小未知」换成按 1000 进位显示的总大小（1000KB → 1MB，1000MB → 1GB）。
        if (info.apkSize <= 0 && info.apkUrl.isNotBlank()) {
            Thread {
                val size = try { UpdateManager.probeApkSize(info.apkUrl) } catch (_: Throwable) { 0L }
                handler.post {
                    if (isFinishing || isDestroyed || downloadStarted || size <= 0) return@post
                    UpdateManager.refreshSizeRow(card.host, size)
                    card.positive.text = "马上更新（${UpdateManager.sizeLabel(size)}）"
                    currentInfo = UpdateManager.UpdateInfo(
                        info.num, info.name, info.apkUrl, info.note, info.htmlUrl, info.date, size
                    )
                }
            }.apply { isDaemon = true; start() }
        }
    }

    /**
     * v1.0.0.108：更新 / 下载 app 提示页也跟随「UI 界面常亮」开关。
     * 本页是独立 Activity，此前没走 ScreenKeepOn，导致开关明明开着、提示框弹出来却照样熄屏
     * （下载 6MB+ 的 APK 要一会儿，屏幕一黑体验很差）。这里和主界面一样在 onResume/onPause
     * 应用 / 清除常亮 Flag，开关关闭时不干预、仍按系统熄屏时间。
     */
    override fun onResume() {
        super.onResume()
        ScreenKeepOn.apply(this)
    }

    override fun onPause() {
        // 离开前台就清掉常亮 Flag，避免关掉开关后 Flag 残留在已暂停的窗口上
        ScreenKeepOn.onPause(this)
        super.onPause()
    }

    /** 原地切成下载进度态：不另弹对话框，省得再被当成广告弹窗。 */
    private fun startDownload(info: UpdateManager.UpdateInfo) {
        downloadStarted = true
        // v1.0.0.96：下载框不再单独显示「安装包总大小」行，只留进度行
        // 「已下载 X / 总大小 Y（百分比）」。
        fun infoText(text: String) = TextView(this).apply {
            this.text = text
            setTextColor(0xFFE6E6F0.toInt())
            textSize = 14f
            setLineSpacing(4f, 1.15f)
        }
        val tv = infoText("准备中…")
        card.host.removeAllViews()
        card.host.addView(tv)
        card.title.text = "正在下载 v${info.name}…"
        card.negative.visibility = View.GONE
        // v1.0.0.123：「这次先忽略」只在提示态有意义，进下载态一并收掉，
        // 使这里与「关于」页下载框（showStyledDialog 单按钮）样式完全一致。
        ignoreBtn?.visibility = View.GONE
        // v1.0.0.108 覆盖版：与提示页「这次先忽略」区分语义 —— 下载中这个按钮明确是中止下载
        card.positive.text = "取消下载"
        card.positive.setOnClickListener {
            canceled.set(true)
            finish()
        }
        UpdateManager.downloadAndInstall(
            activity = this,
            info = info,
            onProgress = { text -> tv.text = text },
            canceled = canceled,
            onDone = { finish() }   // 让主界面回到前台，接上「允许安装未知应用」的后续
        )
    }

    companion object {
        private const val DIM = 0xB3000000.toInt()
    }
}
