package com.baigao.countdown

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * v1.0.0.125：新手指引里的「互动演示台」。
 *
 * 一整块自绘的模拟画面：每一步在某个目标上跳一颗青色光点（光晕呼吸 + 涟漪），
 * 点中光点 → 弹反馈条 + 画面切到下一步的结果，把「UI光点 → 吸引点击 → 得到反馈」
 * 这条路走通，重点演示「新建内置倒计时」的每一步。
 *
 * 铁律：这里只有 Canvas 画出来的假画面，绝不读写 CountdownStore / SharedPreferences，
 * 不挂闹钟、通知、悬浮窗。演示里「建好」的卡片只活在画布上，结束指引后什么都不剩。
 * 墨水屏 flavor 用 EinkSkin.ENABLED 分支把所有颜色压成黑白。
 */
class GuideDemoView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    /** 一步：一句引导 + 一张模拟画面 + 光点位置(归一化) + 点中后的反馈。dx<0 表示收尾页。 */
    private data class Step(
        val tip: String,
        val scene: Int,
        val dx: Float, val dy: Float,
        val feedback: String
    )

    /** 一张模拟画面：标题 + 卡片行 + 表单行 + 底部按钮 + 可选浮层/弹框/备注。 */
    private data class MockScreen(
        val title: String,
        val cards: List<String> = emptyList(),
        val rows: List<String> = emptyList(),
        val buttons: List<String> = emptyList(),
        val dropdown: List<String>? = null,
        val dialog: String? = null,
        val note: String? = null
    )

    private val screens = listOf(
        // 0 主界面
        MockScreen("倒计时", listOf("每分钟的倒计时   30秒", "距离15点50分结束   5天6时"), emptyList(),
            listOf("展开浮窗", "标准模式", "无动画", "青色"),
            note = "主界面：卡片一行一条，底部是快捷按钮行"),
        // 1 添加页
        MockScreen("添加倒计时", emptyList(), listOf(
            "标题：每周例程", "倒计时类型：普通倒计时 ▾", "归零后是否删除：否（归零后保留）▾", "目标时间：2026-12-18 15:50"
        ), listOf("取消", "保存")),
        // 2 类型下拉
        MockScreen("添加倒计时", emptyList(), listOf(
            "标题：每周例程", "倒计时类型：普通倒计时 ▾", "（点开下拉）", "目标时间：系统自动推算"
        ), listOf("取消", "保存"),
            dropdown = listOf("普通倒计时", "✓ 内置倒计时", "100年内倒计时", "每周 / 节气 …")),
        // 3 选中内置档
        MockScreen("添加倒计时", emptyList(), listOf(
            "标题：每周例程", "倒计时类型：内置倒计时 ▾", "归零后是否删除：否（归零后保留）▾", "目标：系统自动推算"
        ), listOf("取消", "保存")),
        // 4 删除确认框
        MockScreen("添加倒计时", emptyList(), listOf(
            "标题：每周例程", "倒计时类型：内置倒计时 ▾", "归零后是否删除：是（归零后删除）▾"
        ), listOf("取消", "保存"),
            dialog = "添加该每周例程倒计时为内置倒计时，删除后重装 / 覆盖安装将不能找回，是否继续？"),
        // 5 保存
        MockScreen("添加倒计时", emptyList(), listOf(
            "标题：每周例程", "倒计时类型：内置倒计时 ▾", "归零后是否删除：是（归零后删除）▾", "目标：系统自动推算"
        ), listOf("取消", "保存")),
        // 6 建好后的主界面
        MockScreen("倒计时", listOf(
            "每分钟的倒计时   30秒", "✓ 每周例程（内置）  5天6时", "距离15点50分结束   5天6时"
        ), emptyList(), listOf("展开浮窗", "标准模式", "无动画", "青色")),
        // 7 悬浮窗
        MockScreen("悬浮窗", listOf("每周例程   5天6时"), emptyList(), listOf("收缩成小条", "拖动位置"),
            note = "悬浮在其它应用之上，标题栏点一下收缩 / 还原"),
        // 8 卡片按钮行（左滑编辑/删除）
        MockScreen("倒计时", listOf(
            "每分钟的倒计时   30秒", "每周例程（内置）  ← 编辑 | 删除", "距离15点50分结束   5天6时"
        ), emptyList(), listOf("显示", "模式", "动画", "提示音")),
        // 9 长按排序 / 多选
        MockScreen("倒计时", listOf(
            "☰ 每周例程（内置）", "☑ 每分钟的倒计时", "全选 / 全不选    收起选中"
        ), emptyList(), listOf("完成")),
        // 10 关于页开关
        MockScreen("关于", emptyList(), listOf(
            "UI界面常亮   ○", "悬浮框常亮   ○", "锁屏通知显示   ○", "吃药常驻通知   ○"
        ), listOf("新手指引", "检查更新")),
        // 11 吃药 / 云备份
        MockScreen("吃药日历", listOf("今日未吃药   09:00 第一剂", "09:00 已设 / 21:00 已设"), emptyList(),
            listOf("备份记录", "恢复记录", "今天已吃药"),
            note = "到点才挂常驻提醒；多设备共用同一云端，无需备份码"),
        // 12 计时器 / 视频
        MockScreen("计时器", listOf("倒计时 05:00", "视频 · 相声小品（逐字字幕）"), emptyList(),
            listOf("开始", "视频", "倍速")),
        // 13 主题 / 显示 / 更新
        MockScreen("关于", emptyList(), listOf(
            "主题色：青 / 绿 / 品红 / 黄 / 橙 / 红 / 金", "跳秒动画：无 / 缩放 / 蒸发 / …",
            "显示模式：标准 … 毫秒模式", "检查更新 → 下载页只有一个「取消下载」"
        ), listOf("主题色", "检查更新")),
        // 14 完成
        MockScreen("演示完成", emptyList(), listOf(
            "以上每一步都只是画布上的模拟", "没有真的添加 / 修改 / 删除任何倒计时", "退出后一切照旧 💙"
        ), listOf(), note = "点下方按钮结束，回到讲解页")
    )

    private val steps = listOf(
        Step("点右下角「＋」新建", 0, 0.86f, 0.90f, "✓ 打开添加页"),
        Step("在「倒计时类型」选内置", 1, 0.52f, 0.32f, "✓ 展开类型列表"),
        Step("点「内置倒计时」", 2, 0.52f, 0.52f, "✓ 已选内置档，目标时间系统推算"),
        Step("内置专属：归零后是否删除", 3, 0.52f, 0.44f, "✓ 选「是」保存时弹确认框"),
        Step("确认框点「是」", 4, 0.34f, 0.66f, "✓ 已确认：归零后删除且不可找回"),
        Step("点「保存」", 5, 0.80f, 0.90f, "✓ 已保存（演示，未真的加入列表）"),
        Step("卡片上点「展开浮窗」", 6, 0.12f, 0.90f, "✓ 悬浮窗打开，可拖动 / 收缩"),
        Step("点悬浮窗标题栏", 7, 0.50f, 0.30f, "✓ 收缩成小条，再点还原"),
        Step("左滑卡片露出编辑 / 删除", 8, 0.70f, 0.36f, "✓ 编辑或删除这条倒计时"),
        Step("长按卡片排序 / 多选", 9, 0.12f, 0.30f, "✓ 拖动改顺序，勾选后批量收起"),
        Step("关于页：三档常亮与通知", 10, 0.12f, 0.32f, "✓ 常亮 / 锁屏通知各管一摊"),
        Step("吃药提醒与云备份", 11, 0.16f, 0.90f, "✓ 到点常驻；备份恢复免令牌"),
        Step("计时器与相声视频", 12, 0.56f, 0.90f, "✓ 逐字字幕，倍速播放"),
        Step("主题色 / 显示 / 更新", 13, 0.14f, 0.90f, "✓ 风格随心，下载页统一"),
        Step("结束演示", 14, -1f, -1f, "")
    )

    private var idx = 0
    private var phase = 0f
    private var feedback: String? = null
    private var feedbackEnd = 0L
    private var busy = false

    /** 进度回调：(当前步, 总步数, 引导文案)。 */
    var onProgress: ((Int, Int, String) -> Unit)? = null
    /** 演示走完回调。 */
    var onDone: (() -> Unit)? = null

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            phase = it.animatedValue as Float
            postInvalidateOnAnimation()
        }
    }

    private fun dp(v: Int): Float = v * resources.displayMetrics.density
    private fun accent() = if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#00FFFF")
    private fun panelBg() = if (EinkSkin.ENABLED) Color.WHITE else Color.parseColor("#13213A")
    private fun cardBg() = if (EinkSkin.ENABLED) Color.parseColor("#F2F2F2") else Color.parseColor("#1D3151")
    private fun bodyText() = if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#E4EEFF")
    private fun dimText() = if (EinkSkin.ENABLED) Color.parseColor("#555555") else Color.parseColor("#9FB3CC")

    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val btnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val btnTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fbBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fbTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        headerPaint.textSize = dp(19); headerPaint.isFakeBoldText = true
        cardTextPaint.textSize = dp(15)
        rowPaint.textSize = dp(14)
        btnTextPaint.textSize = dp(13); btnTextPaint.isFakeBoldText = true
        notePaint.textSize = dp(12)
        tipPaint.textSize = dp(14); tipPaint.isFakeBoldText = true
        fbTextPaint.textSize = dp(15); fbTextPaint.isFakeBoldText = true
        ringPaint.style = Paint.Style.STROKE
        ringPaint.strokeWidth = dp(2)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
        notifyProgress()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    private fun notifyProgress() {
        val s = steps[idx]
        onProgress?.invoke(idx + 1, steps.size, s.tip)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_UP || busy) return true
        val s = steps[idx]
        if (s.dx < 0f || hypot(e.x - s.dx * width, e.y - s.dy * height) <= dp(34)) {
            if (s.dx < 0f) {
                onDone?.invoke()
                return true
            }
            busy = true
            feedback = s.feedback
            feedbackEnd = System.currentTimeMillis() + 1500L
            postDelayed({
                if (idx < steps.size - 1) idx++
                busy = false
                notifyProgress()
                invalidate()
            }, 720L)
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat()
        if (w < 2f || h < 2f) return
        val s = screens[steps[idx].scene]

        panelPaint.color = panelBg()
        c.drawRoundRect(RectF(dp(4), dp(4), w - dp(4), h - dp(4)), dp(16), dp(16), panelPaint)

        headerPaint.color = accent()
        c.drawText(s.title, dp(16), dp(32), headerPaint)

        var y = dp(56)
        for (card in s.cards) {
            cardPaint.color = cardBg()
            c.drawRoundRect(RectF(dp(12), y, w - dp(12), y + dp(52)), dp(10), dp(10), cardPaint)
            cardTextPaint.color = bodyText()
            c.drawText(card, dp(22), y + dp(33), cardTextPaint)
            y += dp(60)
        }
        for (row in s.rows) {
            rowPaint.color = bodyText()
            c.drawText(row, dp(20), y + dp(20), rowPaint)
            y += dp(36)
        }
        if (s.buttons.isNotEmpty()) {
            val n = s.buttons.size
            val bw = (w - dp(28) - dp(8) * (n - 1)) / n
            val by = h - dp(62)
            for (i in 0 until n) {
                val l = dp(14) + i * (bw + dp(8))
                btnPaint.color = if (EinkSkin.ENABLED) Color.parseColor("#E8E8E8") else Color.parseColor("#0B7180")
                c.drawRoundRect(RectF(l, by, l + bw, by + dp(40)), dp(20), dp(20), btnPaint)
                btnTextPaint.color = if (EinkSkin.ENABLED) Color.BLACK else Color.WHITE
                val tw = btnTextPaint.measureText(s.buttons[i])
                c.drawText(s.buttons[i], l + (bw - tw) / 2, by + dp(27), btnTextPaint)
            }
        }
        s.note?.let {
            notePaint.color = dimText()
            c.drawText(it, dp(16), h - dp(72), notePaint)
        }
        s.dropdown?.let { opts ->
            val top = dp(120); val left = w * 0.30f; val right = w * 0.92f
            val bh = dp(44)
            cardPaint.color = if (EinkSkin.ENABLED) Color.WHITE else Color.parseColor("#24406B")
            c.drawRoundRect(RectF(left, top, right, top + bh * opts.size + dp(8)), dp(10), dp(10), cardPaint)
            for (i in opts.indices) {
                if (opts[i].startsWith("✓")) {
                    rowPaint.color = accent(); rowPaint.isFakeBoldText = true
                } else {
                    rowPaint.color = bodyText(); rowPaint.isFakeBoldText = false
                }
                c.drawText(opts[i], left + dp(12), top + dp(30) + i * bh, rowPaint)
            }
        }
        s.dialog?.let { txt ->
            val left = w * 0.08f; val right = w * 0.92f
            val top = h * 0.42f; val bot = h * 0.76f
            cardPaint.color = if (EinkSkin.ENABLED) Color.WHITE else Color.parseColor("#24406B")
            c.drawRoundRect(RectF(left, top, right, bot), dp(14), dp(14), cardPaint)
            rowPaint.color = accent(); rowPaint.isFakeBoldText = true
            c.drawText("归零后删除提醒", left + dp(14), top + dp(30), rowPaint)
            rowPaint.color = bodyText(); rowPaint.isFakeBoldText = false
            val lines = wrap(txt, (right - left - dp(28)).toInt(), rowPaint)
            for (i in lines.indices) c.drawText(lines[i], left + dp(14), top + dp(62) + i * dp(22), rowPaint)
            val by = bot - dp(48)
            for ((i, label) in listOf("是", "否").withIndex()) {
                val bw = (right - left - dp(36)) / 2
                val bl = left + dp(12) + i * (bw + dp(12))
                btnPaint.color = if (EinkSkin.ENABLED) Color.parseColor("#E8E8E8") else Color.parseColor("#0B7180")
                c.drawRoundRect(RectF(bl, by, bl + bw, by + dp(36)), dp(18), dp(18), btnPaint)
                btnTextPaint.color = if (EinkSkin.ENABLED) Color.BLACK else Color.WHITE
                val tw = btnTextPaint.measureText(label)
                c.drawText(label, bl + (bw - tw) / 2, by + dp(25), btnTextPaint)
            }
        }

        val st = steps[idx]
        if (st.dx < 0f) {
            val l = w * 0.26f; val r = w * 0.74f; val t = h - dp(66); val b = t + dp(48)
            btnPaint.color = accent()
            c.drawRoundRect(RectF(l, t, r, b), dp(24), dp(24), btnPaint)
            btnTextPaint.color = if (EinkSkin.ENABLED) Color.WHITE else Color.BLACK
            val label = "完成演示"
            val tw = btnTextPaint.measureText(label)
            c.drawText(label, (l + r - tw) / 2, t + dp(31), btnTextPaint)
        } else {
            drawLightPoint(c, st, w, h)
        }

        val fb = feedback
        if (fb != null && System.currentTimeMillis() < feedbackEnd) {
            val t = dp(52); val b = t + dp(42)
            fbBgPaint.color = if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#0B7180")
            c.drawRoundRect(RectF(dp(12), t, w - dp(12), b), dp(12), dp(12), fbBgPaint)
            fbTextPaint.color = if (EinkSkin.ENABLED) Color.WHITE else Color.WHITE
            c.drawText(fb, dp(24), t + dp(28), fbTextPaint)
        }
    }

    private fun drawLightPoint(c: Canvas, st: Step, w: Float, h: Float) {
        val x = st.dx * w; val y = st.dy * h
        val base = dp(13)
        val pulse = (0.5 + 0.5 * sin(phase * 2 * Math.PI)).toFloat()
        val col = accent()
        glowPaint.shader = RadialGradient(x, y, base * 4.2f,
            Color.argb(if (EinkSkin.ENABLED) 120 else 150, Color.red(col), Color.green(col), Color.blue(col)),
            Color.argb(0, Color.red(col), Color.green(col), Color.blue(col)), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, base * (2.4f + pulse * 1.6f), glowPaint)
        ringPaint.color = if (EinkSkin.ENABLED) Color.BLACK else Color.WHITE
        c.drawCircle(x, y, base + dp(4) + pulse * dp(3), ringPaint)
        dotPaint.color = col
        c.drawCircle(x, y, base, dotPaint)

        val label = st.tip
        val tw = tipPaint.measureText(label)
        val l = (x - tw / 2 - dp(10)).coerceIn(dp(10), (w - tw - dp(20)).coerceAtLeast(dp(10)))
        val ty = if (y > h * 0.55f) y - dp(64) else y + dp(46)
        tipBgPaint.color = if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#0B7180")
        c.drawRoundRect(RectF(l, ty, l + tw + dp(20), ty + dp(32)), dp(10), dp(10), tipBgPaint)
        tipPaint.color = Color.WHITE
        c.drawText(label, l + dp(10), ty + dp(22), tipPaint)
    }

    private fun wrap(text: String, maxWidth: Int, paint: Paint): List<String> {
        val out = mutableListOf<String>(); var line = ""
        for (ch in text) {
            val test = line + ch
            if (paint.measureText(test) > maxWidth && line.isNotEmpty()) {
                out.add(line); line = ch.toString()
            } else line = test
        }
        if (line.isNotEmpty()) out.add(line)
        return out
    }
}
