package com.baigao.countdown

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * v1.0.0.125 覆盖版 3：新手指引里的「互动演示台」。
 *
 * 覆盖版 2 的毛病：画面是自绘的假界面（「标题：每周例程」「每分钟的倒计时 30秒」），
 * 跟本 App 真正的界面是两回事，用户一眼看出「不是我这个 App」。
 * 这一版改为**直接 inflate 本 App 真实的布局资源**（activity_main / activity_add_edit /
 * dialog_styled / floating_countdown / activity_about / activity_medicine /
 * activity_video_timer / item_countdown），灌入演示数据，再把呼吸光点锚到真实控件的 id 上。
 * 于是每一步看到的画面、按钮、字眼、配色都和真机里一模一样（墨水屏 flavor 自动用
 * src/eink/res 的黑白布局，EinkSkin 也会把 GlassBackdrop/文字压成黑白）。
 *
 * 铁律不变：这里只往演示用的 View 上 setText / setAdapter，绝不读写 CountdownStore /
 * SharedPreferences，不挂闹钟、通知、悬浮窗。演示里「建好」的卡片只活在演示页，
 * 退出指引后什么都不剩。
 */
class GuideDemoView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private data class Step(
        val screen: Int,
        val targetId: Int,      // 光点锚到的真实控件 id；-1 表示收尾页
        val tip: String,
        val feedback: String
    )

    private data class DemoCard(val title: String, val sub: String, val time: String, val remark: String)

    /** 一步：一句引导 + 一张真实画面 + 光点锚点 + 点中后的反馈。 */
    private val steps = listOf(
        Step(S_MAIN, R.id.addBtn, "点右下角「＋」新建", "✓ 打开「添加小倒计时」页"),
        Step(S_ADD, R.id.builtInSpinner, "「倒计时类型」选内置倒计时", "✓ 已切到内置倒计时"),
        Step(S_ADD, R.id.deleteOnDoneSpinner, "内置专属：归零后是否删除", "✓ 选「是」保存时会弹确认框"),
        Step(S_CONFIRM, R.id.dialogPositive, "确认框点「是」", "✓ 确认：归零后删除且不可找回"),
        Step(S_ADD, R.id.btnSave, "点「存好啦」保存", "✓ 已保存（演示，未真的加入列表）"),
        Step(S_MAIN_BUILTIN, R.id.itemShow, "卡片上点「收起悬浮窗」", "✓ 悬浮窗打开，可拖动 / 收缩"),
        Step(S_FLOAT, R.id.fCollapse, "点悬浮窗上的「收」", "✓ 收缩成小条，再点还原"),
        Step(S_MAIN_ACTIONS, R.id.itemEdit, "左滑卡片露出编辑 / 删除", "✓ 编辑或删除这条倒计时"),
        Step(S_MAIN_SELECT, R.id.selAllBtn, "长按卡片进入多选", "✓ 全选后一起收起"),
        Step(S_ABOUT, R.id.medicineResidentSwitch, "关于页：吃药常驻通知开关", "✓ 常亮 / 通知各管一摊"),
        Step(S_MEDICINE, R.id.cloudBackupBtn, "吃药日历：备份 / 恢复记录", "✓ 多设备共用云端，无需备份码"),
        Step(S_VIDEO, R.id.timerVideoPlayPause, "计时器：相声视频逐字字幕", "✓ 倍速播放，字幕跟着语音"),
        Step(S_ABOUT, R.id.updateBtn, "主题色 / 检查更新", "✓ 下载页只有一个「取消下载」"),
        Step(S_FINISH, -1, "结束演示", "")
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

    private val screenLayer = FrameLayout(context).apply {
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
    }
    private val coach = CoachLayer(context).apply {
        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT)
        isClickable = true
    }

    /** 当前步光点锚到的真实控件（在屏幕坐标里的中心，相对本 View）。 */
    private var anchorX = -1f
    private var anchorY = -1f

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            phase = it.animatedValue as Float
            coach.postInvalidateOnAnimation()
        }
    }

    init {
        addView(screenLayer)
        addView(coach)
        coach.onTap = { onCoachTap() }
    }

    private fun dp(v: Int): Float = v * resources.displayMetrics.density

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
        renderStep()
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

    private fun onCoachTap() {
        if (busy) return
        val s = steps[idx]
        if (s.targetId >= 0) {
            // 演示台整体可点：光点只作「点这里」的视觉引导，不苛求精准命中，
            // 免得真机尺寸 / 滚动位置差异让用户点不中卡住。
            coach.hintWrong = false
        }
        if (s.targetId < 0) {
            onDone?.invoke()
            return
        }
        busy = true
        coach.hintWrong = false
        feedback = s.feedback
        feedbackEnd = System.currentTimeMillis() + 1500L
        postDelayed({
            if (idx < steps.size - 1) idx++
            busy = false
            renderStep()
            notifyProgress()
        }, 720L)
    }

    // ---------------- 真实布局的演示画面 ----------------

    private fun inflateReal(resId: Int): View {
        screenLayer.removeAllViews()
        val v = LayoutInflater.from(context).inflate(resId, screenLayer, false)
        screenLayer.addView(v, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        return v
    }

    /** 用真实 item_countdown 造一张演示卡片，字段全部走真布局里的 id。 */
    private fun addCard(list: LinearLayout, card: DemoCard, builtIn: Boolean, showActions: Boolean, multi: Boolean) {
        val row = LayoutInflater.from(context).inflate(R.layout.item_countdown, list, false)
        row.findViewById<TextView>(R.id.itemTitle)?.text = card.title
        row.findViewById<TextView>(R.id.itemSub)?.text = card.sub
        row.findViewById<TextView>(R.id.itemTimeHead)?.text = card.time
        row.findViewById<TextView>(R.id.itemTimeLast)?.text = ""
        row.findViewById<TextView>(R.id.itemTimeTail)?.text = ""
        row.findViewById<TextView>(R.id.itemRemark)?.text = card.remark
        row.findViewById<View>(R.id.itemVideo)?.visibility = View.GONE
        row.findViewById<View>(R.id.itemNet)?.visibility = View.GONE
        if (builtIn) row.findViewById<View>(R.id.itemColor)?.visibility = View.GONE
        if (showActions) {
            row.findViewById<View>(R.id.itemActions)?.visibility = View.VISIBLE
            row.post {
                val actions = row.findViewById<View>(R.id.itemActions)
                val front = row.findViewById<View>(R.id.itemFront)
                if (actions != null && front != null) front.translationX = -actions.width.toFloat()
            }
        }
        if (multi) row.findViewById<View>(R.id.itemCheck)?.visibility = View.VISIBLE
        list.addView(row)
    }

    private fun buildMain(mode: Int): View {
        val v = inflateReal(R.layout.activity_main)
        val list = v.findViewById<LinearLayout>(R.id.listContainer) ?: return v
        list.removeAllViews()
        when (mode) {
            S_MAIN -> {
                addCard(list, DemoCard("每分钟倒计时", "内置 · 每分钟归零", "还有 42", "周期循环 · 归零后保留"), true, false, false)
                addCard(list, DemoCard("项目截止", "2026-12-20 18:00", "还有 3 天", "自定义倒计时"), false, false, false)
            }
            S_MAIN_BUILTIN -> {
                addCard(list, DemoCard("每周三晚上8点倒计时", "内置 · 每周三 20:00", "还有 5 天", "已选归零后删除"), true, false, false)
                addCard(list, DemoCard("项目截止", "2026-12-20 18:00", "还有 3 天", "自定义倒计时"), false, false, false)
            }
            S_MAIN_ACTIONS -> {
                addCard(list, DemoCard("每分钟倒计时", "内置 · 每分钟归零", "还有 42", "左滑这条看操作"), true, true, false)
                addCard(list, DemoCard("项目截止", "2026-12-20 18:00", "还有 3 天", "自定义倒计时"), false, false, false)
            }
            S_MAIN_SELECT -> {
                v.findViewById<View>(R.id.selectBar)?.visibility = View.VISIBLE
                v.findViewById<TextView>(R.id.selCountTv)?.text = "已经挑了 2 个"
                addCard(list, DemoCard("每分钟倒计时", "内置 · 每分钟归零", "还有 42", "周期循环"), true, false, true)
                addCard(list, DemoCard("项目截止", "2026-12-20 18:00", "还有 3 天", "自定义倒计时"), false, false, true)
            }
        }
        return v
    }

    /** 真实添加页，按演示进度把类型 / 归零删除 / 保存这些控件摆成内置档的样子。 */
    private fun buildAdd(): View {
        val v = inflateReal(R.layout.activity_add_edit)
        v.findViewById<TextView>(R.id.pageTitle)?.text = "添加小倒计时"
        v.findViewById<android.widget.EditText>(R.id.etTitle)?.setText("每周三晚上8点倒计时")
        fun adapter(spinnerId: Int, items: List<String>, sel: Int) {
            val sp = v.findViewById<Spinner>(spinnerId) ?: return
            sp.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, items).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            sp.post { sp.setSelection(sel) }
        }
        adapter(R.id.builtInSpinner, listOf(BuiltIn.nameOf(BuiltIn.NONE), "内置倒计时"), 1)
        adapter(R.id.loopSpinner, listOf("否（归零就停住）", "是（归零重新计时）"), 1)
        v.findViewById<View>(R.id.deleteOnDoneBlock)?.visibility = View.VISIBLE
        adapter(R.id.deleteOnDoneSpinner, listOf("否（归零后保留）", "是（归零后删除）"), 1)
        adapter(R.id.colorSpinner, ThemeColors.NAMES.toList(), 0)
        adapter(R.id.standardSpinner, CountdownFormatter.allModeNames().toList(), 0)
        adapter(R.id.animSpinner, AnimStyle.NAMES.toList(), 0)
        return v
    }

    /** 添加页之上叠一张真实的 dialog_styled 确认框（真机里点「存好啦」弹的就是它）。 */
    private fun buildConfirm(): View {
        val base = buildAdd()
        val dim = View(context).apply { setBackgroundColor(0x99000000.toInt()) }
        screenLayer.addView(dim, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val card = LayoutInflater.from(context).inflate(R.layout.dialog_styled, screenLayer, false)
        val lp = LayoutParams(MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = android.view.Gravity.CENTER
            leftMargin = dp(16).toInt(); rightMargin = dp(16).toInt()
        }
        card.findViewById<TextView>(R.id.dialogTitle)?.text = "归零后删除提醒"
        val content = card.findViewById<LinearLayout>(R.id.dialogContent)
        content?.addView(TextView(context).apply {
            text = "添加该每周三晚上8点倒计时倒计时为内置倒计时，删除后重装 / 覆盖安装将不能找回，是否继续？"
            setTextColor(Color.parseColor("#FFE4EEFF"))
            textSize = 14f
            setPadding(8, 8, 8, 8)
        })
        card.findViewById<Button>(R.id.dialogNegative)?.text = "否"
        card.findViewById<Button>(R.id.dialogPositive)?.text = "是"
        screenLayer.addView(card, lp)
        return base
    }

    private fun buildFloating(): View {
        screenLayer.removeAllViews()
        val dim = View(context).apply { setBackgroundColor(0xFFE8E8E8.toInt()) }
        screenLayer.addView(dim, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val v = LayoutInflater.from(context).inflate(R.layout.floating_countdown, screenLayer, false)
        val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = android.view.Gravity.CENTER
        }
        v.findViewById<TextView>(R.id.fTitle)?.text = "每周三晚上8点倒计时"
        v.findViewById<TextView>(R.id.fTimeHead)?.text = "还有 5 天 6 时"
        v.findViewById<TextView>(R.id.fTimeLast)?.text = ""
        v.findViewById<TextView>(R.id.fTimeTail)?.text = ""
        v.findViewById<TextView>(R.id.fRemark)?.text = "归零后删除 · 内置"
        screenLayer.addView(v, lp)
        return v
    }

    private fun buildSimple(resId: Int): View = inflateReal(resId)

    private fun buildFinish(): View {
        screenLayer.removeAllViews()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.dialog_bg)
            gravity = android.view.Gravity.CENTER
            val p = dp(16).toInt()
            setPadding(p, dp(28).toInt(), p, dp(28).toInt())
        }
        val title = TextView(context).apply {
            text = "演示完成"
            textSize = 19f
            setTextColor(if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#00FFFF"))
            gravity = android.view.Gravity.CENTER
        }
        val body = TextView(context).apply {
            text = "上面每一步用的都是 App 真实的画面\n演示里没有真的添加 / 修改 / 删除任何数据\n退出后一切照旧 💙"
            textSize = 14f
            setTextColor(if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#E4EEFF"))
            gravity = android.view.Gravity.CENTER
            setLineSpacing(6f, 1.3f)
        }
        box.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        box.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18).toInt() })
        screenLayer.addView(box, LayoutParams(MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = android.view.Gravity.CENTER
            leftMargin = dp(16).toInt(); rightMargin = dp(16).toInt()
        })
        return box
    }

    private fun renderStep() {
        val s = steps[idx]
        val screen: View = when (s.screen) {
            S_MAIN, S_MAIN_BUILTIN, S_MAIN_ACTIONS, S_MAIN_SELECT -> buildMain(s.screen)
            S_ADD -> buildAdd()
            S_CONFIRM -> buildConfirm()
            S_FLOAT -> buildFloating()
            S_ABOUT -> buildSimple(R.layout.activity_about)
            S_MEDICINE -> buildSimple(R.layout.activity_medicine)
            S_VIDEO -> buildSimple(R.layout.activity_video_timer)
            else -> buildFinish()
        }
        anchorX = -1f; anchorY = -1f
        coach.invalidate()
        if (s.targetId >= 0) {
            // 等真正排版完成再定位光点；若目标落在内嵌 ScrollView 的可视区外，先滚进来。
            screen.post { scrollTargetIntoView(screen, s.targetId) }
        }
    }

    private fun scrollTargetIntoView(screen: View, targetId: Int) {
        val target = screen.findViewById<View>(targetId)
            ?: screenLayer.findViewById<View>(targetId)
            ?: return
        // 找到最近的内嵌 ScrollView，把目标滚进可视区
        var p: ViewParent? = target.parent
        while (p != null) {
            if (p is ScrollView) {
                val tLoc = IntArray(2); target.getLocationOnScreen(tLoc)
                val sLoc = IntArray(2); p.getLocationOnScreen(sLoc)
                val top = tLoc[1] - sLoc[1]
                val bot = top + target.height
                if (bot > p.height - dp(16)) p.scrollBy(0, (bot - p.height + dp(48)).toInt())
                else if (top < dp(16)) p.scrollBy(0, (top - dp(48)).toInt())
                break
            }
            p = p.parent
        }
        target.post {
            val tLoc = IntArray(2); target.getLocationOnScreen(tLoc)
            val mLoc = IntArray(2); this.getLocationOnScreen(mLoc)
            anchorX = tLoc[0] - mLoc[0] + target.width / 2f
            anchorY = tLoc[1] - mLoc[1] + target.height / 2f
            coach.invalidate()
        }
    }

    // ---------------- 光点 / 提示 / 反馈覆盖层 ----------------

    private inner class CoachLayer(context: Context) : View(context) {
        val lastX get() = touchX
        val lastY get() = touchY
        var onTap: (() -> Unit)? = null
        var hintWrong = false
        private var touchX = -1f
        private var touchY = -1f

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(2)
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tipBg = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(14); isFakeBoldText = true
        }
        private val fbBg = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(15); isFakeBoldText = true
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.action == MotionEvent.ACTION_UP) {
                touchX = e.x; touchY = e.y
                onTap?.invoke()
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val w = width.toFloat(); val h = height.toFloat()
            if (w < 2f || h < 2f) return
            val accent = if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#00FFFF")
            val s = steps[idx]

            if (s.targetId < 0) {
                val label = "完成演示"
                val bw = dp(150); val bh = dp(46)
                val l = (w - bw) / 2; val t = h - dp(64)
                tipBg.color = accent
                c.drawRoundRect(RectF(l, t, l + bw, t + bh), dp(22), dp(22), tipBg)
                tipPaint.color = if (EinkSkin.ENABLED) Color.WHITE else Color.BLACK
                val tw = tipPaint.measureText(label)
                c.drawText(label, l + (bw - tw) / 2, t + dp(30), tipPaint)
            } else if (anchorX >= 0f && anchorY >= 0f) {
                val x = anchorX; val y = anchorY
                val base = dp(13)
                val pulse = (0.5 + 0.5 * sin(phase * 2 * Math.PI)).toFloat()
                glowPaint.shader = RadialGradient(x, y, base * 4.2f,
                    Color.argb(if (EinkSkin.ENABLED) 120 else 150, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    Color.argb(0, Color.red(accent), Color.green(accent), Color.blue(accent)), Shader.TileMode.CLAMP)
                c.drawCircle(x, y, base * (2.4f + pulse * 1.6f), glowPaint)
                ringPaint.color = if (EinkSkin.ENABLED) Color.BLACK else Color.WHITE
                c.drawCircle(x, y, base + dp(4) + pulse * dp(3), ringPaint)
                dotPaint.color = accent
                c.drawCircle(x, y, base, dotPaint)

                val label = s.tip
                val tw = tipPaint.measureText(label)
                val l = (x - tw / 2 - dp(10)).coerceIn(dp(10), (w - tw - dp(20)).coerceAtLeast(dp(10)))
                val ty = if (y > h * 0.6f) y - dp(62) else y + dp(44)
                tipBg.color = if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#0B7180")
                c.drawRoundRect(RectF(l, ty, l + tw + dp(20), ty + dp(32)), dp(10), dp(10), tipBg)
                tipPaint.color = Color.WHITE
                c.drawText(label, l + dp(10), ty + dp(22), tipPaint)
            }
            if (hintWrong) {
                val label = "点画面上跳动的那个光点"
                val tw = tipPaint.measureText(label)
                tipBg.color = Color.parseColor("#CC8A5A00")
                c.drawRoundRect(RectF((w - tw) / 2 - dp(10), dp(6), (w + tw) / 2 + dp(10), dp(40)), dp(8), dp(8), tipBg)
                tipPaint.color = Color.WHITE
                c.drawText(label, (w - tw) / 2, dp(28), tipPaint)
            }
            val fb = feedback
            if (fb != null && System.currentTimeMillis() < feedbackEnd) {
                val t = dp(52); val b = t + dp(42)
                fbBg.color = if (EinkSkin.ENABLED) Color.BLACK else Color.parseColor("#0B7180")
                c.drawRoundRect(RectF(dp(12), t, w - dp(12), b), dp(12), dp(12), fbBg)
                fbPaint.color = Color.WHITE
                c.drawText(fb, dp(24), t + dp(28), fbPaint)
            }
        }
    }

    companion object {
        private const val MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val S_MAIN = 0
        private const val S_MAIN_BUILTIN = 1
        private const val S_MAIN_ACTIONS = 2
        private const val S_MAIN_SELECT = 3
        private const val S_ADD = 4
        private const val S_CONFIRM = 5
        private const val S_FLOAT = 6
        private const val S_ABOUT = 7
        private const val S_MEDICINE = 8
        private const val S_VIDEO = 9
        private const val S_FINISH = 10
    }
}
