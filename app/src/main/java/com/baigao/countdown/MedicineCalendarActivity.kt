package com.baigao.countdown

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import java.util.Locale
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan

/**
 * 吃药日历：按月显示哪天吃了药、哪天没吃。
 *
 * - 已吃药（正常记录）：青色实心圆；补记：琥珀色实心圆 + 右上角「补」角标；
 *   未吃药（今天之前的日子）：淡红底；今天未吃：青色描边；未来日期：淡灰、不可点。
 * - 点过去 / 今天的格子先弹同款玻璃确认框：补记选「是」才记、撤销选「是」才撤，
 *   选「否」一律什么都不改；补记时间为当前时间，并登记「补记」标志。
 * - 顶部 ‹ › 切换月份，统计行显示本月已吃 / 未吃，以及补记 / 正常记录各多少天。
 *
 * 风格沿用液态玻璃：glass_bg 底 + GlassBackdrop 光斑 + circle_btn 青色按钮。
 */
class MedicineCalendarActivity : Activity() {

    private lateinit var monthTv: TextView
    private lateinit var grid: LinearLayout
    private lateinit var statTv: TextView
    /** v1.0.0.65：本月每条「已吃药」记录的具体时间。 */
    private lateinit var recordTv: TextView
    private lateinit var todayBtn: Button
    /** v1.0.0.77：吃药记录云端备份 / 恢复 / 删除（都不用填令牌）。 */
    private lateinit var cloudStatusTv: TextView
    private lateinit var cloudDeleteBtn: Button
    /** v1.0.0.119：跨设备 / 跨平台备份码入口。 */
    private lateinit var cloudPortableBtn: Button

    /** 当前显示的月份（day 恒为 1）。 */
    private val shown = Calendar.getInstance()
    private val today = Calendar.getInstance()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_medicine)
        // 点到点「该吃药了」闹钟通知进日历：那条到点提醒先收掉；
        // v1.0.0.118「今日未吃药」常驻条故意不清 —— 必须点下面的「今天已吃药」才消失。
        MedicineReminder.cancelNotification(this)

        monthTv = findViewById(R.id.monthTv)
        grid = findViewById(R.id.gridContainer)
        statTv = findViewById(R.id.statTv)
        recordTv = findViewById(R.id.recordTv)
        todayBtn = findViewById(R.id.todayBtn)
        cloudStatusTv = findViewById(R.id.cloudStatusTv)
        cloudDeleteBtn = findViewById(R.id.cloudDeleteBtn)
        cloudPortableBtn = findViewById(R.id.cloudPortableBtn)
        cloudDeleteBtn.visibility = View.GONE
        refreshCloudArea()
        findViewById<Button>(R.id.cloudBackupBtn).setOnClickListener { confirmCloudBackup() }
        findViewById<Button>(R.id.cloudRestoreBtn).setOnClickListener { confirmCloudRestore() }
        cloudDeleteBtn.setOnClickListener { confirmCloudDelete() }
        cloudPortableBtn.setOnClickListener { showPortableDialog() }

        shown.set(Calendar.DAY_OF_MONTH, 1)
        shown.firstDayOfWeek = Calendar.MONDAY

        findViewById<TextView>(R.id.backBtn).setOnClickListener { finish() }
        findViewById<Button>(R.id.prevBtn).setOnClickListener {
            shown.add(Calendar.MONTH, -1)
            render()
        }
        findViewById<Button>(R.id.nextBtn).setOnClickListener {
            shown.add(Calendar.MONTH, 1)
            render()
        }
        todayBtn.setOnClickListener {
            val taken = MedicineReminder.isTaken(this)
            if (taken) {
                // v204：撤销记录也要先确认，选「否」就原样保留
                confirmUndo("今天", MedicineReminder.todayKey())
            } else {
                MedicineReminder.setTaken(this, true)
                val at = MedicineReminder.takenTimeText(this)
                val msg = if (at.isNotEmpty()) "已经记下今天吃药啦（$at）"
                    else "已经记下今天吃药啦"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                render()
            }
        }
        findViewById<Button>(R.id.timesBtn).setOnClickListener { showTimesPicker() }
        findViewById<Button>(R.id.doseEditBtn).setOnClickListener {
            DoseEditor.showDialog(this) { render() }
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        // 屏幕常亮开关：开启时本应用在前台保持屏幕常亮不锁屏
        ScreenKeepOn.apply(this)
        today.timeInMillis = System.currentTimeMillis()
        render()
    }

    override fun onPause() {
        super.onPause()
        // 离开前台就清掉常亮 Flag，避免关掉开关后 Flag 残留在已暂停的窗口上
        ScreenKeepOn.onPause(this)
    }

    // ---------------- v1.0.0.72：吃药记录云端备份 ----------------

    /** 云端设置区的状态行：备份 / 恢复 / 删除都免令牌，什么都不用填。 */
    private fun cloudStatusBase(): String =
        "最近备份：${MedicineCloudSync.lastSyncText(this)}"

    private fun updateCloudStatus() {
        cloudStatusTv.text = cloudStatusBase()
    }

    /**
     * v1.0.0.77：云端没有备份时藏起「删除记录」按钮；有备份才显示，并显示当前份数。
     * 查询失败保留上一次按钮状态，不让网络抖动把按钮弄没。
     */
    private fun refreshCloudArea() {
        updateCloudStatus()
        MedicineCloudSync.listBackups(this) { listed ->
            runOnUiThread {
                if (isFinishing || !listed.ok) return@runOnUiThread
                cloudDeleteBtn.visibility =
                    if (listed.backups.isEmpty()) View.GONE else View.VISIBLE
                cloudStatusTv.text = cloudStatusBase() +
                        "\n云端现有 ${listed.backups.size} 份备份。"
            }
        }
    }

    /** 同款玻璃对话框显示同步结果（成功 / 失败都用这一套）。 */
    private fun showCloudResult(r: MedicineCloudSync.Result) {
        UpdateManager.showStyledDialog(
            this,
            if (r.ok) "云端同步" else "没成功",
            "好呀",
            null
        ) { content ->
            content.addView(TextView(this).apply {
                text = r.message
                textSize = 14f
                setTextColor(Color.parseColor("#FFEAF6FF"))
            })
        }
    }

    /**
     * v1.0.0.75：点「备份记录」先匿名看一下云端已有几份备份，
     * 按「没有备份 / 已有备份」显示不同确认文案，点确认才在云端新建一份备份。
     */
    private fun confirmCloudBackup() {
        if (isFinishing) return
        val btn = findViewById<Button>(R.id.cloudBackupBtn)
        btn.isEnabled = false
        MedicineCloudSync.listBackups(this) { listed ->
            runOnUiThread {
                btn.isEnabled = true
                if (isFinishing) return@runOnUiThread
                if (!listed.ok) {
                    showCloudResult(MedicineCloudSync.Result(false, listed.message)); return@runOnUiThread
                }
                val body = if (listed.backups.isEmpty()) {
                    "云端目前没有吃药备份记录，现在是否要备份吃药记录到云端？\n\n" +
                            "会把本机当前全部吃药记录（含正常 / 补记标志和每条的精确时间）存成云端第一份备份。"
                } else {
                    val sb = StringBuilder("云端目前有 ${listed.backups.size} 个吃药备份记录：\n")
                    listed.backups.forEachIndexed { i, b ->
                        sb.append("\n${i + 1}. ${b.timeText}")
                        sb.append("\n   正常吃药 ${b.normal} 天 · 补记吃药 ${b.makeup} 天")
                    }
                    sb.append("\n\n现在是否要备份记录到云端，创建新的吃药备份记录？\n旧备份会保留，不会被覆盖。")
                    sb.toString()
                }
                UpdateManager.showStyledDialog(
                    this, "备份吃药记录到云端", "备份", "取消",
                    onPositive = { doCloudBackup() }
                ) { host -> host.addView(dialogText(body)) }
            }
        }
    }

    /** 真正执行云端备份：失败提示原因，成功后刷新状态。 */
    private fun doCloudBackup() {
        if (isFinishing) return
        val btn = findViewById<Button>(R.id.cloudBackupBtn)
        btn.isEnabled = false
        MedicineCloudSync.backup(this) { r ->
            runOnUiThread {
                btn.isEnabled = true
                showCloudResult(r)
                if (r.ok) refreshCloudArea()
            }
        }
    }

    /**
     * v1.0.0.75：点「恢复记录」先匿名列出云端备份。
     * 没有备份 → 只有一个「确定」按钮的提示框；有备份 → 在确认框里单选一份再恢复。
     */
    private fun confirmCloudRestore() {
        if (isFinishing) return
        val btn = findViewById<Button>(R.id.cloudRestoreBtn)
        btn.isEnabled = false
        MedicineCloudSync.listBackups(this) { listed ->
            runOnUiThread {
                btn.isEnabled = true
                if (isFinishing) return@runOnUiThread
                if (!listed.ok) {
                    showCloudResult(MedicineCloudSync.Result(false, listed.message)); return@runOnUiThread
                }
                if (listed.backups.isEmpty()) {
                    UpdateManager.showStyledDialog(
                        this, "从云端恢复吃药记录", "确定", null
                    ) { host ->
                        host.addView(dialogText("云端目前没有吃药备份记录，无法从云端恢复。\n\n请先在本机点「备份记录」上传一份，再来恢复。"))
                    }
                    return@runOnUiThread
                }

                var group: RadioGroup? = null
                val idToIndex = HashMap<Int, Int>()
                val intro = "云端目前有 ${listed.backups.size} 个吃药备份记录：\n" +
                        "现在是否要从云端恢复吃药记录？\n" +
                        "选择某一个吃药备份记录点击确定，完成吃药记录恢复动作。" +
                        "\n默认选中第一份，点其它备份即可改选。"
                UpdateManager.showStyledDialog(
                    this, "从云端恢复吃药记录", "确定", "取消",
                    onPositive = {
                        val picked = pickedBackupIndex(group, idToIndex)
                        if (picked < 0) {
                            Toast.makeText(this, "请先选一份要恢复的备份", Toast.LENGTH_SHORT).show()
                            return@showStyledDialog
                        }
                        val id = listed.backups[picked].id
                        btn.isEnabled = false
                        MedicineCloudSync.restore(this, id) { r ->
                            runOnUiThread {
                                btn.isEnabled = true
                                showCloudResult(r)
                                if (r.ok) render()
                                refreshCloudArea()
                            }
                        }
                    }
                ) { host ->
                    host.addView(dialogText(intro))
                    val rg = RadioGroup(this)
                    rg.orientation = LinearLayout.VERTICAL
                    var firstId = View.NO_ID
                    listed.backups.forEachIndexed { i, b ->
                        val rb = RadioButton(this)
                        rb.id = View.generateViewId()
                        if (i == 0) firstId = rb.id
                        idToIndex[rb.id] = i
                        rb.text = "${i + 1}. ${b.timeText}\n   正常 ${b.normal} 天 · 补记 ${b.makeup} 天"
                        rb.setTextColor(Color.parseColor("#FFEAF6FF"))
                        rb.textSize = 13f
                        rb.buttonTintList = ColorStateList.valueOf(Color.parseColor("#00D8FF"))
                        val lp = RadioGroup.LayoutParams(
                            RadioGroup.LayoutParams.MATCH_PARENT,
                            RadioGroup.LayoutParams.WRAP_CONTENT
                        )
                        lp.topMargin = dp(6)
                        rb.layoutParams = lp
                        rg.addView(rb)
                    }
                    group = rg
                    host.addView(rg)
                    // v1.0.0.77：先加进 RadioGroup 再 check，确保界面选中态与 group.checkedRadioButtonId 一致
                    if (firstId != View.NO_ID) rg.check(firstId)
                }
            }
        }
    }

    /**
     * v1.0.0.77：按 RadioGroup 真正记录的 checkedRadioButtonId 取下标，
     * 不再靠子 View 顺序 / 临时 isChecked，避免界面显示和实际恢复的备份对不上。
     */
    private fun pickedBackupIndex(group: RadioGroup?, idToIndex: Map<Int, Int>): Int {
        if (group == null) return -1
        val checked = group.checkedRadioButtonId
        if (checked == View.NO_ID) return -1
        return idToIndex[checked] ?: -1
    }

    /**
     * v1.0.0.77：点「删除记录」先匿名列出云端备份。
     * 云端一份都没有时按钮本来就隐藏；这里再兜底一次，并提示无需删除。
     * 有备份时在确认框里逐份列出时间 / 正常天数 / 补记天数，勾选一份或多份后确定删除。
     */
    private fun confirmCloudDelete() {
        if (isFinishing) return
        cloudDeleteBtn.isEnabled = false
        MedicineCloudSync.listBackups(this) { listed ->
            runOnUiThread {
                cloudDeleteBtn.isEnabled = true
                if (isFinishing) return@runOnUiThread
                if (!listed.ok) {
                    showCloudResult(MedicineCloudSync.Result(false, listed.message))
                    return@runOnUiThread
                }
                if (listed.backups.isEmpty()) {
                    cloudDeleteBtn.visibility = View.GONE
                    showCloudResult(MedicineCloudSync.Result(true, "云端目前没有吃药备份记录，无需删除。"))
                    return@runOnUiThread
                }

                val body = StringBuilder("云端目前有 ${listed.backups.size} 个吃药备份记录：\n")
                listed.backups.forEachIndexed { i, b ->
                    body.append("\n${i + 1}. ${b.timeText}")
                    body.append("\n   正常吃药 ${b.normal} 天 · 补记吃药 ${b.makeup} 天")
                }
                body.append("\n\n现在是否要从云端删除吃药记录？")
                body.append("\n选择一个或几个吃药备份记录点击确定，完成吃药记录云端删除动作。")
                body.append("\n只删云端备份，本机吃药日历里的记录不会变。")

                val boxes = ArrayList<CheckBox>()
                UpdateManager.showStyledDialog(
                    this, "从云端删除吃药记录", "确定删除", "取消",
                    onPositive = {
                        val ids = boxes.filter { it.isChecked }
                            .mapNotNull { it.tag as? String }
                            .toSet()
                        if (ids.isEmpty()) {
                            Toast.makeText(this, "请先选至少一份要删除的备份", Toast.LENGTH_SHORT).show()
                            return@showStyledDialog
                        }
                        doCloudDelete(ids)
                    }
                ) { host ->
                    host.addView(dialogText(body.toString()))
                    listed.backups.forEachIndexed { i, b ->
                        val cb = CheckBox(this)
                        cb.tag = b.id
                        cb.text = "${i + 1}. ${b.timeText}\n   正常 ${b.normal} 天 · 补记 ${b.makeup} 天"
                        cb.setTextColor(Color.parseColor("#FFEAF6FF"))
                        cb.textSize = 13f
                        cb.isChecked = false
                        cb.buttonTintList = ColorStateList.valueOf(Color.parseColor("#00D8FF"))
                        val lp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                        lp.topMargin = dp(6)
                        cb.layoutParams = lp
                        host.addView(cb)
                        boxes.add(cb)
                    }
                }
            }
        }
    }

    /** 真正执行云端删除：成功后立刻刷新份数与删除按钮显隐。 */
    private fun doCloudDelete(ids: Set<String>) {
        if (isFinishing) return
        cloudDeleteBtn.isEnabled = false
        MedicineCloudSync.deleteBackups(this, ids) { r ->
            runOnUiThread {
                cloudDeleteBtn.isEnabled = true
                showCloudResult(r)
                refreshCloudArea()
            }
        }
    }

    // ---------------- v1.0.0.119：跨设备 / 跨平台备份码 ----------------

    /** 复制文本到系统剪贴板，跨设备 / 跨平台时直接粘到备忘录或电脑即可。 */
    private fun copyText(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "已复制$label", Toast.LENGTH_SHORT).show()
    }

    /**
     * 一个入口同时给出：云端原始地址（浏览器可访问）、每份备份的短备份码、
     * 平台通用 JSON，以及粘贴备份码 / JSON 恢复的输入框。
     */
    private fun showPortableDialog() {
        if (isFinishing) return
        cloudPortableBtn.isEnabled = false
        MedicineCloudSync.listBackups(this) { listed ->
            runOnUiThread {
                cloudPortableBtn.isEnabled = true
                if (isFinishing) return@runOnUiThread
                if (!listed.ok) {
                    showCloudResult(MedicineCloudSync.Result(false, listed.message)); return@runOnUiThread
                }

                var group: RadioGroup? = null
                val idToIndex = HashMap<Int, Int>()
                var input: EditText? = null
                UpdateManager.showStyledDialog(
                    this, "跨设备 / 跨平台备份恢复", "从粘贴内容恢复", "取消",
                    onPositive = {
                        val text = input?.text?.toString().orEmpty()
                        if (text.isBlank()) {
                            Toast.makeText(this, "请先粘贴备份码或 JSON 内容", Toast.LENGTH_SHORT).show()
                            return@showStyledDialog
                        }
                        cloudPortableBtn.isEnabled = false
                        MedicineCloudSync.restoreFromPortable(this, text) { r ->
                            runOnUiThread {
                                cloudPortableBtn.isEnabled = true
                                showCloudResult(r)
                                if (r.ok) render()
                                refreshCloudArea()
                            }
                        }
                    }
                ) { host ->
                    host.addView(dialogText(
                        "云端地址（浏览器 / 其它设备打开就能读到同一份 JSON）：\n" +
                                MedicineCloudSync.cloudUrl() +
                                "\n\n选一份备份，可复制备份码（另一台安卓设备粘贴即可恢复），" +
                                "或复制平台通用 JSON（电脑 / 网页 / 其它 App 都能解析）。"
                    ))
                    host.addView(Button(this).apply {
                        text = "复制云端地址"
                        textSize = 14f
                        setTextColor(Color.parseColor("#FFEAF6FF"))
                        background = resources.getDrawable(R.drawable.pill_btn, null)
                        setOnClickListener { copyText("云端地址", MedicineCloudSync.cloudUrl()) }
                    })

                    if (listed.backups.isEmpty()) {
                        host.addView(dialogText("云端目前没有备份，请先点「备份记录」上传一份。"))
                    } else {
                        val rg = RadioGroup(this)
                        rg.orientation = LinearLayout.VERTICAL
                        var firstId = View.NO_ID
                        listed.backups.forEachIndexed { i, b ->
                            val rb = RadioButton(this)
                            rb.id = View.generateViewId()
                            if (i == 0) firstId = rb.id
                            idToIndex[rb.id] = i
                            rb.text = "${i + 1}. ${b.timeText}\n   正常 ${b.normal} 天 · 补记 ${b.makeup} 天"
                            rb.setTextColor(Color.parseColor("#FFEAF6FF"))
                            rb.textSize = 13f
                            rb.buttonTintList = ColorStateList.valueOf(Color.parseColor("#00D8FF"))
                            val lp = RadioGroup.LayoutParams(
                                RadioGroup.LayoutParams.MATCH_PARENT,
                                RadioGroup.LayoutParams.WRAP_CONTENT
                            )
                            lp.topMargin = dp(6)
                            rb.layoutParams = lp
                            rg.addView(rb)
                        }
                        group = rg
                        host.addView(rg)
                        if (firstId != View.NO_ID) rg.check(firstId)

                        host.addView(Button(this).apply {
                            text = "复制所选备份码"
                            textSize = 14f
                            setTextColor(Color.parseColor("#FFEAF6FF"))
                            background = resources.getDrawable(R.drawable.pill_btn, null)
                            setOnClickListener {
                                val idx = pickedBackupIndex(group, idToIndex)
                                if (idx < 0) {
                                    Toast.makeText(this@MedicineCalendarActivity, "请先选一份备份", Toast.LENGTH_SHORT).show()
                                    return@setOnClickListener
                                }
                                copyText("备份码", MedicineCloudSync.backupCode(listed.backups[idx].id))
                            }
                        })
                        host.addView(Button(this).apply {
                            text = "复制平台通用 JSON"
                            textSize = 14f
                            setTextColor(Color.parseColor("#FFEAF6FF"))
                            background = resources.getDrawable(R.drawable.pill_btn, null)
                            setOnClickListener {
                                val idx = pickedBackupIndex(group, idToIndex)
                                if (idx < 0) {
                                    Toast.makeText(this@MedicineCalendarActivity, "请先选一份备份", Toast.LENGTH_SHORT).show()
                                    return@setOnClickListener
                                }
                                MedicineCloudSync.exportPortable(listed.backups[idx].id) { r ->
                                    runOnUiThread {
                                        if (!r.ok) showCloudResult(MedicineCloudSync.Result(false, r.message))
                                        else copyText("通用 JSON", r.text)
                                    }
                                }
                            }
                        })
                    }

                    host.addView(dialogText("在另一台设备 / 其它平台粘贴备份码或通用 JSON，点「从粘贴内容恢复」即可："))
                    input = EditText(this).apply {
                        hint = "CDM1|... 或 { \"format\": ... }"
                        textSize = 13f
                        setTextColor(Color.parseColor("#FFEAF6FF"))
                        setHintTextColor(Color.parseColor("#8FA0B8"))
                        minLines = 3
                        val lp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                        lp.topMargin = dp(6)
                        layoutParams = lp
                    }
                    host.addView(input)
                }
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** 圆形背景：已吃药（青实心）/ 未吃药（淡红）/ 今天（青描边）/ 未来（淡灰）。 */
    private fun bubble(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        if (stroke != 0) setStroke(dp(2), stroke)
    }

    private fun render() {
        val fmt = MedicineReminder.keyFormat()
        val taken = MedicineReminder.takenKeys(this)

        monthTv.text = String.format(
            Locale.getDefault(), "%d年%d月",
            shown.get(Calendar.YEAR), shown.get(Calendar.MONTH) + 1
        )

        // ---------- 日期格子 ----------
        val first = shown.clone() as Calendar
        first.set(Calendar.DAY_OF_MONTH, 1)
        first.firstDayOfWeek = Calendar.MONDAY
        val daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH)
        // 周一为第一列：Calendar 的 DAY_OF_WEEK 以周日=1 起算，(dow+5)%7 即周一起的偏移
        val lead = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7

        val cells = ArrayList<Int>()
        repeat(lead) { cells.add(0) }
        for (d in 1..daysInMonth) cells.add(d)
        while (cells.size % 7 != 0) cells.add(0)

        grid.removeAllViews()
        var i = 0
        while (i < cells.size) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42)
            )
            for (k in 0 until 7) {
                row.addView(cellView(cells[i + k], fmt, taken))
            }
            grid.addView(row)
            i += 7
        }

        // ---------- 统计 ----------
        var took = 0
        var missed = 0
        var makeup = 0
        val mk = MedicineReminder.makeupKeys(this)
        for (d in 1..daysInMonth) {
            val c = shown.clone() as Calendar
            c.set(Calendar.DAY_OF_MONTH, d)
            val key = fmt.format(c.time)
            val isFuture = c.get(Calendar.YEAR) > today.get(Calendar.YEAR) ||
                    (c.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
                            c.get(Calendar.DAY_OF_YEAR) > today.get(Calendar.DAY_OF_YEAR))
            if (isFuture) continue
            if (taken.contains(key)) {
                took++
                if (mk.contains(key)) makeup++
            } else missed++
        }
        val normal = took - makeup
        val medN = MedicineReminder.timesPerDay(this)
        val statBase = SpannableStringBuilder(
            "本月吃过 ${took} 天 · 还没吃 ${missed} 天" +
                    if (missed > 0) "（没吃药的日子可以在日历里补记哦）" else ""
        )
        // v204：本月补记 / 正常记录各多少天，跟着格子实时刷新
        statBase.append("\n本月补记 ${makeup} 天 · 正常记录 ${normal} 天")
        if (medN > 1) {
            statBase.append("\n每天会提醒 ${medN} 次哦：")
                .append(MedicineReminder.doseScheduleSpannable(this))
        }
        statBase.append("\n服药时机：${MedicineReminder.DOSE_CONTEXTS.joinToString(" / ")}")
        statTv.text = statBase

        // ---------- 今日按钮 ----------
        todayBtn.text = if (MedicineReminder.isTaken(this)) "撤销今天记录" else "今天已吃药"

        // ---------- v1.0.0.65：逐条列出本月「已吃药」的具体时间 ----------
        renderRecords(fmt, taken)
    }

    /**
     * v1.0.0.65：本月吃药记录逐条显示「已吃药」的具体时间，
     * 统一格式 yyyy年MM月dd日 星期x HH时:mm分:ss秒（如 2026年11月22日 星期日 15时:56分:22秒）；
     * 升级前只记到日期的旧记录明确标注。
     * v204：每条末尾带「（补记）」/「（正常）」标志，补记标琥珀色，一眼分得清。
     */
    private fun renderRecords(fmt: java.text.SimpleDateFormat, taken: Set<String>) {
        val mk = MedicineReminder.makeupKeys(this)
        val sb = SpannableStringBuilder("本月吃药记录 · 已吃药的具体时间")
        val lines = ArrayList<Pair<String, Boolean>>()
        for (d in 1..shown.getActualMaximum(Calendar.DAY_OF_MONTH)) {
            val c = shown.clone() as Calendar
            c.set(Calendar.DAY_OF_MONTH, d)
            val key = fmt.format(c.time)
            if (!taken.contains(key)) continue
            val isMakeup = mk.contains(key)
            val at = MedicineReminder.takenTimeText(this, key)
            if (at.isNotEmpty()) {
                lines.add(at to isMakeup)
            } else {
                val p = key.split("-")
                val day = if (p.size == 3) "${p[0]}年${p[1]}月${p[2]}日" else key
                // v203：旧记录虽然没记下时刻，日期后面依旧跟着那天的星期，整列格式统一
                val week = if (p.size == 3) {
                    val y = p[0].toIntOrNull(); val mo = p[1].toIntOrNull(); val dy = p[2].toIntOrNull()
                    if (y != null && mo != null && dy != null) TargetTimeText.weekdayOfDate(y, mo - 1, dy) else ""
                } else ""
                val body = if (week.isEmpty()) "$day（旧记录只记到日期）"
                    else "$day $week（旧记录只记到日期）"
                lines.add(body to isMakeup)
            }
        }
        if (lines.isEmpty()) {
            sb.append("\n本月还没有吃药记录哦")
        } else {
            for ((body, isMakeup) in lines.asReversed()) {
                sb.append("\n").append(body)
                val start = sb.length
                sb.append(if (isMakeup) "（补记）" else "（正常）")
                sb.setSpan(
                    ForegroundColorSpan(if (isMakeup) 0xFFFFC24D.toInt() else 0xFF7CF6C8.toInt()),
                    start, sb.length, SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        recordTv.text = sb
    }

    private fun cellView(day: Int, fmt: java.text.SimpleDateFormat, taken: Set<String>): FrameLayout {
        val box = FrameLayout(this)
        box.layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        if (day <= 0) return box

        val c = shown.clone() as Calendar
        c.set(Calendar.DAY_OF_MONTH, day)
        val key = fmt.format(c.time)

        val sameYear = c.get(Calendar.YEAR) == today.get(Calendar.YEAR)
        val isToday = sameYear && c.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
        val isFuture = (c.get(Calendar.YEAR) > today.get(Calendar.YEAR)) ||
                (sameYear && c.get(Calendar.DAY_OF_YEAR) > today.get(Calendar.DAY_OF_YEAR))
        val isTaken = taken.contains(key)
        val isMakeup = isTaken && MedicineReminder.isMakeup(this, key)

        val tv = TextView(this)
        tv.text = day.toString()
        tv.gravity = Gravity.CENTER
        tv.textSize = 14f
        tv.setShadowLayer(2f, 0f, 1f, 0xCC000000.toInt())

        when {
            isMakeup -> {
                // v204：补记用琥珀实心圆，和正常记录的青色实心圆一眼分得开
                tv.background = bubble(0xFFFFC24D.toInt(), 0)
                tv.setTextColor(0xFF3A2000.toInt())
            }
            isTaken -> {
                tv.background = bubble(0xFF00FFFF.toInt(), 0)
                tv.setTextColor(0xFF001018.toInt())
            }
            isFuture -> {
                tv.background = bubble(0x1AFFFFFF, 0)
                tv.setTextColor(0xFF7C86A3.toInt())
            }
            isToday -> {
                tv.background = bubble(0x00000000, 0xFF4DFBFF.toInt())
                tv.setTextColor(0xFF4DFBFF.toInt())
            }
            else -> {
                // 已经过去却没记录：淡红底，一眼看出漏了
                tv.background = bubble(0x3CFF5A6E.toInt(), 0)
                tv.setTextColor(0xFFFFD8DE.toInt())
            }
        }
        val lp = FrameLayout.LayoutParams(dp(34), dp(34))
        lp.gravity = Gravity.CENTER
        box.addView(tv, lp)

        // v204：右上角「补」角标，落在圆形右上角外侧，不压住日期数字
        if (isMakeup) {
            val badge = TextView(this)
            badge.text = "补"
            badge.gravity = Gravity.CENTER
            badge.textSize = 8f
            badge.setTextColor(0xFF3A2000.toInt())
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFFF3D0.toInt())
                setStroke(dp(1), 0xFFE08A00.toInt())
            }
            val bp = FrameLayout.LayoutParams(dp(14), dp(14))
            bp.gravity = Gravity.TOP or Gravity.END
            box.addView(badge, bp)
        }

        // 过去与今天的格子可点：先弹同款玻璃确认框，选「是」才补记 / 撤销
        if (!isFuture) {
            box.setOnClickListener {
                if (MedicineReminder.isTaken(this, key)) confirmUndo(monthLabel(day), key)
                else confirmMakeup(monthLabel(day), key)
            }
        }
        return box
    }

    private fun monthLabel(day: Int): String =
        "${shown.get(Calendar.MONTH) + 1}月${day}日"

    /** 两个确认框共用的正文样式：与「关于」页、更新提示等玻璃提示框一致。 */
    private fun dialogText(s: String): TextView = TextView(this).apply {
        text = s
        setTextColor(0xFFE4EEFF.toInt())
        textSize = 14f
        setLineSpacing(0f, 1.45f)
        setShadowLayer(2f, 0f, 1f, 0xCC000000.toInt())
        setPadding(dp(4), dp(6), dp(4), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    /**
     * v204 补记确认框：选「是」才补记，选「否」什么都不改。
     * 补记的时间就是当前时间（setTaken 写 System.currentTimeMillis()），
     * 并登记补记标志，日历格子与本月记录都会标上「补记」。
     */
    private fun confirmMakeup(label: String, key: String) {
        if (isFinishing) return
        val now = MedicineReminder.currentTimeText()
        UpdateManager.showStyledDialog(
            activity = this,
            title = "要补记这一天的吃药记录吗",
            positiveText = "是",
            negativeText = "否",
            cancelable = true,
            onPositive = {
                MedicineReminder.setTaken(this, true, key, makeup = true)
                val at = MedicineReminder.takenTimeText(this, key)
                val msg = if (at.isNotEmpty()) "已经补记 $label 啦（$at · 补记）"
                    else "已经补记 $label 啦（补记）"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                render()
            }
        ) { host ->
            host.addView(
                dialogText(
                    "要把 $label 记为「已吃药」吗？\n\n" +
                            "选「是」就补记，时间记为当前时间：\n$now\n" +
                            "日历格子和本月记录里都会标上「补记」，和正常记录区分开；\n" +
                            "选「否」就不补记，什么都不改。"
                )
            )
        }
    }

    /** v204 撤销确认框：选「是」才撤销记录，选「否」原样保留。 */
    private fun confirmUndo(label: String, key: String) {
        if (isFinishing) return
        UpdateManager.showStyledDialog(
            activity = this,
            title = "要撤销这一天的吃药记录吗",
            positiveText = "是",
            negativeText = "否",
            cancelable = true,
            onPositive = {
                MedicineReminder.setTaken(this, false, key)
                Toast.makeText(this, "已经撤销 $label 的记录啦", Toast.LENGTH_SHORT).show()
                render()
            }
        ) { host ->
            host.addView(
                dialogText(
                    "要把 $label 的吃药记录撤销吗？\n\n" +
                            "选「是」就撤销，这一天会重新变成「还没吃」，" +
                            "记录的具体时间和补记标志也一并清掉；\n" +
                            "选「否」就不撤销，记录原样保留。"
                )
            )
        }
    }

    /** 「每天次数」选择：1/2/3/4 次（与「关于」页同一逻辑）。 */
    private fun showTimesPicker() {
        if (isFinishing) return
        val opts = arrayOf("1 次 / 天", "2 次 / 天", "3 次 / 天", "4 次 / 天")
        val cur = MedicineReminder.timesPerDay(this) - 1
        AlertDialog.Builder(this)
            .setTitle("每天想提醒几次呀")
            .setSingleChoiceItems(opts, cur) { d, which ->
                MedicineReminder.setTimesPerDay(this, which + 1)
                render()
                d.dismiss()
                Toast.makeText(this, "已经设为每天 ${which + 1} 次啦", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("先不了", null)
            .show()
    }
}
