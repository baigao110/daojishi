package com.baigao.countdown

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * v1.0.0.125：新手指引。
 *
 * 设计原则（务必保持）：
 * 1. **纯演示**：整页只把功能「讲 / 画」出来，绝不写任何真实数据 ——
 *    不碰 CountdownStore、不写 SharedPreferences、不挂闹钟 / 通知 / 悬浮窗。
 *    所以「结束指引后内容不保留」是由结构保证的：根本没有产生任何内容。
 * 2. **覆盖全部功能**：下面 PAGES 把主版倒计时的每一档能力都过一遍，
 *    新增功能时在这里补一页 / 补一条即可。
 * 3. **风格一致**：卡片、青色小标题、胶囊按钮全部复用dialog_styled / circle_btn
 *    同一套；墨水屏 flavor 由 EinkSkin 自动压成黑白，无需单独布局。
 *
 * 触发：关于页「新手指引」按钮随时可看；首次安装 / 覆盖升级由 GuideManager 自动拉起。
 */
class GuideActivity : Activity() {

    private data class Section(val head: String, val lines: List<String>)
    private data class Page(val title: String, val sections: List<Section>, val demo: Boolean = false)

    /** 引导页内容：涵盖主版倒计时的所有功能。 */
    private val pages: List<Page> = listOf(
        Page("欢迎使用倒计时", listOf(
            Section("这是什么", listOf(
                "一款轻量、无广告、纯原生 Kotlin 写的倒计时工具。添加好后可在主界面查看，也能让它悬浮在其它应用之上，随时瞄一眼还剩多久。",
                "当前演示由「新手指引」提供：接下来每一页只做讲解与演示，不会真的往你的列表里添加、修改或删除任何倒计时，看完退出后一切照旧。"
            )),
            Section("三步上手", listOf(
                "① 点右下角「＋」→ 添加倒计时；",
                "② 回到主界面看它一秒一秒地跳；",
                "③ 想要时时刻刻看到，就把它「展开」到悬浮窗 / 锁屏通知。"
            )),
            Section("本次演示包含", listOf(
                "先走一遍「互动演示」——画面里会跳出光点，点它就有反馈，带你亲手走一遍新建内置倒计时的每一步；随后是十站图文讲解：添加与编辑、内置倒计时、卡片按钮、排序与删除、悬浮窗、锁屏与常亮、吃药提醒、云端备份、计时器与视频、主题与显示模式、更新与设置。"
            ))
        )),

        // v1.0.0.125：互动演示台 —— UI 光点 → 吸引点击 → 得到反馈，重点走「新建内置倒计时」全流程。
        // 整页是 GuideDemoView 自绘的模拟画面，点中光点只弹反馈、切画面，绝不写任何真实数据。
        Page("互动演示 · 点光点走一遍", listOf(
            Section("怎么玩", listOf(
                "看画面里跳动的光点：它落在当前该点的位置，点它一下 → 弹出反馈、画面切到下一步的结果，跟着走完就能学会新建内置倒计时和各档功能。",
                "整场演示全是画布上的模拟画面，不会真的添加 / 修改 / 删除任何数据，也不需要任何权限；走完点「完成演示」继续后面的图文讲解。"
            ))
        ), demo = true),

        Page("一、添加与编辑倒计时", listOf(
            Section("从哪进", listOf(
                "主界面右下角「＋」→「添加倒计时」，进入编辑页。"
            )),
            Section("能填什么", listOf(
                "标题、目标日期与时间；显示模式、跳秒动画、提示音与备注一并设好，保存即生效。",
                "备注可写任何提醒文字，时间制式在「关于」页切换 24 / 12 小时制。",
                "随手记的毫秒模式等高级格式在显示模式里按需选。"
            )),
            Section("怎么改 / 删", listOf(
                "卡片向左滑，露出「编辑 / 删除」两颗按钮；手指推多少它们就跟着淡入滑出，松手吸到位还会轻轻回弹。",
                "不想左滑也能改：直接在卡片按钮行点「提示音名称」就能换铃声。"
            ))
        )),

        Page("二、内置倒计时", listOf(
            Section("有哪些档位", listOf(
                "添加时「倒计时类型」挑「内置倒计时」，可选：常规、每周、每周三 20 点、当月、双 12、今年、除夕、春节初一、24 节气，以及 100 年内倒计时等，目标时刻由系统自动推算。",
                "内置档到点会自动进入下一周期（每周、每月、节气等滚动型），不用手动改日期。"
            )),
            Section("归零后是否删除", listOf(
                "编辑内置倒计时时多一档「归零后是否删除」：选「否（归零后保留）」到点照旧留着；选「是（归零后删除）」保存时会弹确认框，点「是」则归零后自动删掉。",
                "被删的内置倒计时写有不可找回标记 —— 覆盖安装 / 重装都不会再带回来，动手前请想清楚。"
            )),
            Section("找回", listOf(
                "普通误删的内置项可用「＋」菜单里的「找回小内置」按快照还原设置（已勾选归零删除并到点的除外）。"
            ))
        )),

        Page("三、卡片上的按钮行", listOf(
            Section("四颗常用按钮", listOf(
                "显示：切换这条是否在悬浮窗 / 锁屏里显示；",
                "模式：循环切换显示格式，只剩一种时按钮自动收起；",
                "动画：循环切换跳秒动画（无 / 缩放 / 蒸发 / 坠落 / 像素化 / 碎片化 / 燃烧 / 震撼）；",
                "提示音：点名称打开系统铃声选择器，为每条单独指定。"
            )),
            Section("显示格式", listOf(
                "标准 / 小时 / 分钟 / 秒 / 天 / 时分秒 / 天时分秒 / 天时分 / 分秒，以及按真实剩余毫秒递减的「毫秒模式」。",
                "内置滚动档只保留对它有意义的格式，不给点不动的按钮。"
            )),
            Section("毫秒模式", listOf(
                "按真实时刻算整段剩余毫秒并约 30 帧/秒刷新：还剩 3 分 5 秒 432 毫秒就显示「185432毫秒」，内置 / 普通 / 新建倒计时都生效。"
            ))
        )),

        Page("四、排序与批量删除", listOf(
            Section("拖动排序", listOf(
                "长按卡片并往上 / 下拖即可改顺序，长按到账会轻震一下提示「可以拖了」，松手即保存。",
                "拖出来的顺序单独记着，不顶掉出厂顺序；内置项同样拖得动。"
            )),
            Section("多选删除", listOf(
                "长按卡片后原地抬手 → 进多选：每行右上角出现勾选框，点这一行就是勾上 / 取消。",
                "横幅中间还有「全选 / 全不选」，勾选几条再点「收起选中」一次收掉；只有一条时这两颗自动收起。",
                "内置项照样存成快照，之后可用「找回小内置」原样捞回。"
            )),
            Section("单条删除", listOf(
                "左滑卡片点「删除」即可移除；确认框点「先不了」或右滑收回，卡片都会顺滑滑回原位。"
            ))
        )),

        Page("五、悬浮窗", listOf(
            Section("能做什么", listOf(
                "把倒计时「展开」成悬浮窗后，可拖动位置、点标题栏收缩成小条；玻璃透明度只淡化背景，标题 / 备注 / 目标时间 / 数字始终全亮。",
                "跳秒动画在悬浮窗里和列表同帧生效，不打折。"
            )),
            Section("即时刷新", listOf(
                "添加或改完倒计时，保存返回这一下就把最新数据推过去：新窗当场建好、当场刷上数字和备注，不用等服务下一跳。"
            )),
            Section("悬浮框常亮", listOf(
                "「关于」页的「悬浮框常亮」打开后，悬浮窗展开时屏幕一直亮着；收缩成小条则跟随系统熄屏时间。"
            ))
        )),

        Page("六、锁屏通知与常亮", listOf(
            Section("锁屏 / 通知栏倒计时", listOf(
                "「关于」页打开「锁屏通知显示」：展开过的倒计时以常驻通知显示在通知栏 / 锁屏上，标题、数字、模式、备注与配色和悬浮窗一致，每秒跳秒；点通知直接回主界面。",
                "后台被系统冻住时另有「唤醒刷新」闹钟兜底，息屏下也接着跳。"
            )),
            Section("测试与排障", listOf(
                "点「测试锁屏通知」立刻发一条真实倒计时，按电源键锁屏即可验货；下面状态行显示开了没 / 有几条在走秒 / 刷新服务在不在跑。",
                "锁屏上看不到就点「锁屏上看不到？点我打开锁屏通知设置」一键跳到应用信息页打开「锁屏显示 / 静默通知」。",
                "「通知体检」一键自查权限、渠道与后台限制，不过关可跳转修复。"
            )),
            Section("三档常亮", listOf(
                "UI 界面常亮管开 App 时；悬浮框常亮管悬浮窗展开时；锁屏通知常亮管锁屏通知在时 —— 各管一摊，需要「显示在其他应用上层」权限时开关会引导你去开。"
            ))
        )),

        Page("七、吃药提醒", listOf(
            Section("怎么设", listOf(
                "「＋」菜单 →「吃药提醒」：可设每天 N 次、每次服药时刻与时机（8 选 1），到点发系统通知，通知上带「已吃药」按钮，点一下即记进吃药日历（按天显示，支持补记）。",
                "三路冗余闹钟 + 30 分钟守护 + 巡检补发，退出 App 后仍按时提醒。"
            )),
            Section("今日未吃药常驻提醒", listOf(
                "到了今天最早一剂的服药时间后，通知栏会挂一条「今日未吃药」常驻提醒：划不掉、删不掉；点通知进吃药日历，点「今天已吃药」后才消失，凌晨零点自动收起。",
                "没到点（含零点刚过）不挂、不打扰；多剂按第一剂时间算。可在「关于」页用「吃药常驻通知」开关关掉。"
            )),
            Section("云端备份恢复", listOf(
                "吃药记录支持跨设备 / 跨平台云备份：所有设备共用同一云端空间，一台点「备份记录」上传，另一台（或重装后）点「恢复记录」就能看到同一份并一键恢复，无需备份码或令牌。"
            ))
        )),

        Page("八、计时器与视频", listOf(
            Section("计时器", listOf(
                "「＋」菜单 →「计时器」设一段时长开始倒数，到点提醒；进度会落盘，重进接着走。"
            )),
            Section("相声 / 小品视频", listOf(
                "计时器卡片上的「视频」按钮会随机播放内置相声 / 小品到计时器归零；画面上滑出进度条，可拖动 seek、点画面暂停 / 继续，还能 1 → 1.5 → 2 倍速循环。",
                "39 段全部带真实逐字中文字幕：按自身音频的毫秒时间轴逐字高亮，联网更新下载的完整段也加载各自字幕，绝不拿片名冒充台词、也不套错轴。",
                "联网可更新完整素材，下载进度常显「已下载 X / 总大小 Y（百分比）」。"
            ))
        )),

        Page("九、主题与显示", listOf(
            Section("七种主题色", listOf(
                "青 / 绿 / 品红 / 黄 / 橙 / 红 / 金七种柔色，老数据按同序号自动迁移；名称文字另有提亮色，在深色玻璃卡上看得清。",
                "编辑页下拉框与卡片「颜色」按钮共用同一份色板，一处改两边一致。"
            )),
            Section("跳秒动画", listOf(
                "无 / 缩放 / 蒸发 / 坠落 / 像素化 / 碎片化 / 燃烧 / 震撼，列表与悬浮窗同帧生效。"
            )),
            Section("显示模式与制式", listOf(
                "标准到毫秒共九档格式按需要切；备注时间可在「关于」页切 24 / 12 小时制。"
            ))
        )),

        Page("十、更新与设置", listOf(
            Section("检查更新", listOf(
                "App 内自动检查新版本：发现新版本弹应用内更新提示页（普通 Activity，避开弹窗拦截），点「马上更新」在应用内下载并安装；后台还有周期巡检，不用打开 App 也能收到通知。",
                "下载页只有一个「取消下载」按钮，样式处处一致；更新日志按日期分组可随时翻看。"
            )),
            Section("更新提示方式", listOf(
                "「关于」页下拉框选自动 / 弹出提示 / 只发通知；「检查更新」按钮随时手动查 newest。"
            )),
            Section("其它设置", listOf(
                "屏幕常亮三档开关、锁屏通知与排障、药常驻开关、24 / 12 小时制、免责声明，都在「关于」页。",
                "免责声明首次安装或升级时弹一次，「关于」页可随时再看。"
            ))
        )),

        Page("完成 · 开始使用", listOf(
            Section("记住三件事", listOf(
                "① 右下角「＋」添加倒计时；",
                "② 左滑改 / 删，长按排序或多选删除；",
                "③ 展开到悬浮窗 / 锁屏通知，走到哪儿都看得到。"
            )),
            Section("随时重看", listOf(
                "「关于」页的「新手指引」按钮可随时把这份演示再看一遍；覆盖安装升级后也会自动再演示一次。"
            )),
            Section("演示不落地", listOf(
                "本指引全程只是讲解与演示：没有往你的列表里加过任何一条倒计时，也没改过任何设置。点「完成指引」退出后，一切保持原样。",
                "祝使用愉快 💙"
            ))
        ))
    )

    private var index = 0
    private lateinit var titleTv: TextView
    private lateinit var progressTv: TextView
    private lateinit var contentBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var prevBtn: Button
    private lateinit var nextBtn: Button
    private lateinit var skipBtn: Button

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "新手指引"
        buildUi()
        render()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.glass_bg)
        }

        // 顶部：标题 + 进度 + 演示不落地提示
        titleTv = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF00FFFF.toInt())
        }
        progressTv = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(0xFFB9C6D9.toInt())
        }
        val hint = TextView(this).apply {
            text = "演示模式：只看不落地，退出后一切照旧"
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(0xFFFFA63D.toInt())
        }
        root.addView(titleTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })
        root.addView(progressTv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) })
        root.addView(hint, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(2); bottomMargin = dp(10) })

        // 中部：一张同风格玻璃卡 + 可滚动内容
        scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.dialog_bg)
        }
        scroll.addView(contentBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll)

        // 底部：上一步 / 跳过 / 下一步
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        prevBtn = pillBtn("上一步")
        skipBtn = pillBtn("跳过")
        nextBtn = pillBtn("下一步")
        prevBtn.layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { rightMargin = dp(6) }
        skipBtn.layoutParams = LinearLayout.LayoutParams(0, dp(50), 1f).apply { leftMargin = dp(6); rightMargin = dp(6) }
        nextBtn.layoutParams = LinearLayout.LayoutParams(0, dp(50), 1.4f).apply { leftMargin = dp(6) }
        prevBtn.setOnClickListener { if (index > 0) { index--; render() } }
        skipBtn.setOnClickListener { finish() }
        nextBtn.setOnClickListener {
            if (index < pages.size - 1) { index++; render() } else finish()
        }
        bar.addView(prevBtn)
        bar.addView(skipBtn)
        bar.addView(nextBtn)
        root.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10); bottomMargin = dp(14) })

        setContentView(root)
    }

    private fun pillBtn(text: String): Button = Button(this).apply {
        this.text = text
        textSize = 15f
        isAllCaps = false
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(0xFF001018.toInt())
        setBackgroundResource(R.drawable.circle_btn)
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(0xFFFFA63D.toInt())
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    private fun bodyLine(text: String): TextView = TextView(this).apply {
        this.text = "  · $text"
        textSize = 14f
        setTextColor(0xFFE4EEFF.toInt())
        setLineSpacing(4f, 1.15f)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(3) }
    }

    private fun render() {
        val page = pages[index]
        titleTv.text = page.title
        progressTv.text = "第 ${index + 1} / ${pages.size} 步"
        prevBtn.isEnabled = index > 0
        nextBtn.text = if (index == pages.size - 1) "完成指引" else "下一步"
        contentBox.removeAllViews()
        if (page.demo) {
            // 互动演示页：标题/进度由 demo 自己回调刷新，底部三颗按钮在演示时收起，
            // 避免「下一步」与「点光点推进」两套推进方式打架。
            prevBtn.visibility = View.GONE
            skipBtn.visibility = View.GONE
            nextBtn.visibility = View.GONE
            val demo = GuideDemoView(this)
            demo.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(520)
            ).apply { topMargin = dp(8) }
            demo.onProgress = { cur, total, tip ->
                progressTv.text = "互动演示 $cur / $total 步 · $tip"
            }
            demo.onDone = {
                if (index < pages.size - 1) { index++; render() } else finish()
            }
            contentBox.addView(demo)
        } else {
            prevBtn.visibility = View.VISIBLE
            skipBtn.visibility = View.VISIBLE
            nextBtn.visibility = View.VISIBLE
            for (s in page.sections) {
                contentBox.addView(sectionTitle(s.head))
                for (line in s.lines) contentBox.addView(bodyLine(line))
            }
        }
        scroll.post { scroll.scrollTo(0, 0) }
    }

    companion object {
        /** 从任意 Context 拉起指引（About 按钮 / 首启自动演示都用这个）。 */
        fun start(ctx: android.content.Context) {
            ctx.startActivity(android.content.Intent(ctx, GuideActivity::class.java))
        }
    }
}
