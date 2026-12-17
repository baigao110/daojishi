package com.baigao.countdown

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan

/**
 * 每日吃药提醒（纯框架实现，零第三方依赖）。
 *
 * 三件事：
 * 1. 每天在用户设定的时刻（默认 09:00）发一条系统通知，通知上带「已吃药」按钮；
 * 2. 点「已吃药」把当天记进吃药记录，通知自动消失；
 * 3. 记录以「yyyy-MM-dd」为键存在 SharedPreferences 里，供「吃药日历」按天显示。
 *
 * 开关与提醒时间都在「关于」页里改（默认关闭）；关掉后闹钟一并取消。
 *
 * ---------- v1.0.0.21：为什么退出 App 后就不提醒了 ----------
 * 只挂一个 AlarmManager 精确闹钟，在下面几种情况里会「静默失效」：
 *   - 国产 ROM 从最近任务划掉卡片 = 强制停止，系统会**把这个应用的所有闹钟清掉**，
 *     而且停止状态下的包连开机广播都收不到，于是再也不会重排；
 *   - Doze 期间 `setExactAndAllowWhileIdle` 会被推迟到维护窗口，早上那种长时间静置
 *     的场景能晚几十分钟。
 * 所以这里改成**三路冗余 + 同一天只提醒一次**：
 *   ① `setAlarmClock`（系统级闹钟，能穿透 Doze，不需要精确闹钟权限）；
 *   ② 每天重复的非精确闹钟（主路被 ROM 清掉时兜底，提前/延后触发都不会重复打扰）；
 *   ③ JobScheduler 周期巡检（15 分钟一趟、重启自动恢复）：发现闹钟没了就补挂，
 *      发现今天该提醒的时刻已过却还没提醒过就**补发**通知。
 * 另外每次打开 App 都会 `catchUp()`：如果今天的提醒点已经过了却没响过，立刻补一条。
 *
 * ---------- v1.0.0.24：改了「下次提醒」之后仍然收不到 ----------
 * 前面三路在「改过时间」这一档上还是会漏：主路只挂一个点，ROM 一旦把闹钟清掉或推迟，
 * 当天就再没机会。于是再加两档：
 *   - 到点后 2 分钟、30 分钟各补响一次（REQ 4116 / 4117）；
 *   - 精确闹钟（REQ 4118）与系统闹钟同一时刻再挂一路；
 *   - 巡检再加一个入口（更新检查的 JobService 里也跑一次），并记下「上次真正发出提醒」的时刻，
 *     自检页一眼能分清是「压根没发」还是「发了但被系统拦下」。
 */
object MedicineReminder {

    /**
     * 渠道 id 带版本后缀：渠道重要性一旦定下来就不能就地修改，被系统/用户降成
     * 「无声通知」后 notify() 会静默失败（不报错、不显示）。换新 id = 重置回最高级。
     */
    const val CHANNEL_ID = "medicine_reminder_v26"
    /** 历代旧渠道，一律清掉。 */
    private val OLD_CHANNEL_IDS = listOf("medicine_reminder", "medicine_reminder_high")
    /** 状态通知渠道：用户主动开启「吃药常驻通知」时才显示「已开启」状态，不响铃。 */
    const val STATUS_CHANNEL_ID = "medicine_reminder_status_v33"
    /** v1.0.0.118 常驻提醒渠道：今日未吃药时一直挂着，划不掉、不响铃。 */
    const val RESIDENT_CHANNEL_ID = "medicine_resident_v118"
    /** 闹钟通知当前是否正在展示：存展示当天日期，非空=展示中；跨天即视为过期失效。 */
    private const val KEY_ALARM_DATE = "alarm_showing_date"
    const val ACTION_ALARM = "com.baigao.countdown.action.MEDICINE_ALARM"
    const val ACTION_TAKEN = "com.baigao.countdown.action.MEDICINE_TAKEN"
    /** 「复活闹钟」：划掉应用卡片 / 守护服务被销毁后，由它把闹钟与守护服务重新接上。 */
    const val ACTION_REVIVE = "com.baigao.countdown.action.MEDICINE_REVIVE"
    /** 用户手动划掉「每日吃药提醒 · 已开启」状态通知：记下「别再自动贴回来」。 */
    const val ACTION_STATUS_DISMISSED = "com.baigao.countdown.action.MEDICINE_STATUS_DISMISSED"
    /** 用户划掉 / 点「关闭守护」关掉「吃药提醒守护中」前台服务通知：当天不再自动贴回来。 */
    const val ACTION_GUARD_DISMISSED = "com.baigao.countdown.action.MEDICINE_GUARD_DISMISSED"
    /** v1.0.0.118：凌晨零点闹钟到点，只收掉昨天的「今日未吃药」常驻通知，不立刻重贴。 */
    const val ACTION_MIDNIGHT_CANCEL = "com.baigao.countdown.action.MEDICINE_MIDNIGHT_CANCEL"

    private const val PREF = "medicine_reminder"
    private const val KEY_ENABLED = "enabled"
    /** 吃药常驻通知开关（默认关：不再自动在通知栏贴状态条；用户主动打开才显示）。 */
    private const val KEY_RESIDENT_ON = "resident_on"
    /** 一次性迁移标记：老版本默认开着常驻状态条，升级到本版时关掉一次（不覆盖用户之后的选择）。 */
    private const val KEY_RESIDENT_MIGRATED = "resident_migrated_v196"
    /**
     * v1.0.0.118：常驻通知升级为「今日未吃药就一直挂着、划不掉、点今天已吃药才消失」。
     * 这是一次性开关迁移：老版本默认关着、用户不主动开就永远看不到新功能，
     * 所以升级到本版第一次读取时默认打开（之后仍可在「关于」页手动关）。
     */
    private const val KEY_RESIDENT_V118_MIGRATED = "resident_v118_migrated"
    /** 常驻通知当前展示的是哪一天（跨天先撤掉旧条，再由短抑制窗口控制何时重贴）。 */
    private const val KEY_RESIDENT_DATE = "resident_notif_date"
    /** 零点收起后短暂抑制重贴，避免守护服务 / 亮屏自愈在同一秒又把它贴回来。 */
    private const val KEY_RESIDENT_SUPPRESSED_AT = "resident_suppressed_at"
    private const val MIDNIGHT_SUPPRESS_MS = 5 * 60 * 1000L
    private const val KEY_HOUR = "hour"
    private const val KEY_MINUTE = "minute"
    private const val KEY_TIMES_PER_DAY = "times_per_day"
    private const val KEY_DOSE_TIMES = "dose_times"
    private const val KEY_DOSE_CONTEXTS = "dose_contexts"
    private const val KEY_TAKEN = "taken"
    /** v1.0.0.65：已吃药的具体时刻（精确到秒）：taken_at_<yyyy-MM-dd> 存 epoch 毫秒。 */
    private const val KEY_TAKEN_AT_PREFIX = "taken_at_"
    /** v204：由吃药日历点日期格子「补记」写下的日期集合，用来和当天的正常记录区分开。 */
    private const val KEY_MAKEUP = "makeup_keys"
    /** 手动关掉守护通知的日期（yyyy-MM-dd）：只静音当天，次日有新的吃药需求时自动恢复。 */
    private const val KEY_GUARD_MUTED_DATE = "guard_muted_date"

    /** 8 种「服药时机」选项（在吃药时间面板里 8 选 1）。 */
    val DOSE_CONTEXTS = arrayOf("空腹服", "餐前服", "随餐服", "餐后服", "晨服", "睡前服", "间隔固定服", "发作前服")
    val DOSE_CONTEXT_DESC = arrayOf(
        "空腹服：餐前1小时或餐后2小时，适合左甲状腺素钠、阿仑膦酸钠等受食物干扰大的药物。",
        "餐前服：餐前30分钟，适合胃黏膜保护药、促胃动力药，能让药物提前接触起效部位。",
        "随餐服：吃饭的同时服药，适合部分降糖药、脂溶性维生素，可增强吸收或降低胃肠刺激。",
        "餐后服：餐后15-30分钟，适合阿司匹林、布洛芬等刺激性药物，减少胃肠道不适。",
        "晨服：早晨6-8点，适合激素类药物，模拟人体自然分泌节律，大幅降低副作用。",
        "睡前服：入睡前15-30分钟，适合安眠药、助眠类抗过敏药、他汀类降脂药，匹配夜间药效需求。",
        "间隔固定服：按每6/8/12小时均匀间隔服用，适合抗生素、部分降压药，维持稳定血药浓度。",
        "发作前服：晕车药上车前半小时、止喘药哮喘易发时段前服用，提前覆盖症状高峰。"
    )
    /** 各剂次已提醒记录：set of "yyyy-MM-dd#i"，保证同一剂一天只发一次。 */
    private const val KEY_NOTIFIED_DOSES = "notified_doses"
    /** 漏服超过此窗口（默认 4 小时）视为已漏，不再补发，避免补发骚扰。 */
    private const val LATE_WINDOW = 4L * 60 * 60 * 1000
    /** 上次挂载闹钟的时刻（自检页显示用）。 */
    private const val KEY_LAST_SCHEDULE = "last_schedule"
    /** 用户手动指定的「下一次提醒」时刻（毫秒；0 = 未指定，按每天固定时刻推算）。 */
    private const val KEY_NEXT_CUSTOM = "next_custom"
    /** 上次真正发出通知的时刻（自检页显示，用来判断「压根没发」还是「发了被拦」）。 */
    private const val KEY_LAST_NOTIFY_TIME = "last_notify_time"

    private const val NOTIF_ID = 20331
    /** 常驻状态通知 id：与到点提醒的闹钟通知 NOTIF_ID 区分，二者可同时常驻、互不顶替。 */
    private const val STATUS_NOTIF_ID = 20332
    /** v1.0.0.118：「今日未吃药」常驻提醒，独立 id，不与到点闹钟 / 旧状态条互相顶替。 */
    private const val RESIDENT_NOTIF_ID = 20334
    private const val REQ_ALARM = 4111
    private const val REQ_ALARM_BACKUP = 4114
    /** 补响 1：到点后 2 分钟再试一次（主路被系统推迟 / 丢掉时兜住）。 */
    private const val REQ_ALARM_RETRY1 = 4116
    /** 补响 2：到点后 30 分钟再试一次。 */
    private const val REQ_ALARM_RETRY2 = 4117
    /** 精确闹钟：与系统闹钟同一时刻，多一路就有多一分准时（没权限会被 catch 掉）。 */
    private const val REQ_ALARM_EXACT = 4118
    private const val REQ_ALARM_SHOW = 4115
    private const val REQ_TAKEN = 4112
    private const val REQ_OPEN = 4113
    /** 状态通知被用户划掉时的 deleteIntent 请求码（与闹钟 / 守护的都不同）。 */
    private const val REQ_STATUS_DISMISS = 4123
    /** v1.0.0.118 零点收起常驻通知的闹钟请求码。 */
    private const val REQ_MIDNIGHT_CANCEL = 4136
    /** 全屏意图（息屏时直接弹吃药页）用的请求码。 */
    private const val REQ_FULL = 4119
    /** 每小时守护闹钟：只要有任何一路还活着，就能在 1 小时内把全链路自愈回来。 */
    private const val REQ_ALARM_WATCHDOG = 4120
    /** 复活闹钟：划掉卡片 / 服务被销毁后 1.5 秒触发，把守护服务重新拉起。 */
    private const val REQ_REVIVE = 4121
    /**
     * 每个剂次各自一条「系统级闹钟」的请求码起点（4130..4133）。
     * 以前只挂最近的一剂，后面几剂要等前一剂响了才会重挂 —— 这一路被 ROM 丢掉或推迟，
     * 当天后面的剂次就全没了。现在未来 24 小时内的每一剂都有独立的闹钟。
     */
    private const val REQ_DOSE_BASE = 4130
    /** 每 30 分钟一趟、能穿透 Doze 的精确守护闹钟。 */
    private const val REQ_WATCHDOG_EXACT = 4134
    /** 上次「到点却因没有通知权限被拦下」的时刻（自检页显示用）。 */
    private const val KEY_LAST_BLOCKED = "last_blocked"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 当前闹钟通知展示的是哪一天（非空=正在展示；跨天即过期）。 */
    private fun alarmShowingDate(ctx: Context): String =
        prefs(ctx).getString(KEY_ALARM_DATE, "") ?: ""

    /** 标记闹钟通知是否正在展示（展示中记当天日期，false 则清空）。 */
    private fun setAlarmShowing(ctx: Context, showing: Boolean) {
        prefs(ctx).edit().putString(KEY_ALARM_DATE, if (showing) todayKey() else "").apply()
    }

    // ---------------- 开关与提醒时间 ----------------

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    /**
     * 吃药常驻通知开关。
     *
     * v1.0.0.118 起语义改为「今日未吃药就常驻、划不掉、点今天已吃药才消失、零点自动收起」。
     * 老版本这个开关默认关着，升级用户不主动打开就永远看不到新功能，所以这里做一次性
     * 迁移把开关打开；之后用户仍可在「关于」页手动关掉，手动选择会被尊重。
     */
    fun isResidentOn(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (!p.getBoolean(KEY_RESIDENT_V118_MIGRATED, false)) {
            p.edit()
                .putBoolean(KEY_RESIDENT_MIGRATED, true)
                .putBoolean(KEY_RESIDENT_V118_MIGRATED, true)
                .putBoolean(KEY_RESIDENT_ON, true)
                .apply()
            cancelStatusNotification(ctx)
        }
        return p.getBoolean(KEY_RESIDENT_ON, true)
    }

    fun setResidentOn(ctx: Context, on: Boolean) {
        // 用户主动设置过就补上迁移标记，避免下一次读取时被一次性迁移覆盖回去
        prefs(ctx).edit()
            .putBoolean(KEY_RESIDENT_MIGRATED, true)
            .putBoolean(KEY_RESIDENT_ON, on)
            .apply()
        syncMedicineNotification(ctx)
    }

    /** 用户手动划掉状态通知：等价于关掉常驻开关，之后任何自愈路径都不会再自动贴回来。 */
    fun onStatusDismissed(ctx: Context) {
        if (!isResidentOn(ctx)) return
        setResidentOn(ctx, false)
    }

    /**
     * 「吃药提醒守护中」这条前台服务通知该不该显示（v1.0.0.63 / versionCode 198）。
     *
     * 旧版只要提醒总开关开着就无条件 startForeground()，于是今天已经点过「已吃药」、
     * 吃药日历里当日已有记录，通知栏还一直挂着守护条；用户手动删掉，下一次亮屏 /
     * 解锁 / 充电 / 每 30 分钟精确守护又会把它重新贴回来。现在三种情况一律不显示：
     * - 提醒总开关关闭；
     * - 用户手动关掉 / 划掉过守护通知（只在当天静音，次日自动恢复）；
     * - 吃药日历里当天已有吃药记录（今天该吃的都吃了，不必再守着）。
     * 唯一例外：手动指定过还没到的「下一次提醒」，那条仍要保住后台链路。
     */
    fun shouldShowGuard(ctx: Context): Boolean {
        if (!isEnabled(ctx)) return false
        if (prefs(ctx).getString(KEY_GUARD_MUTED_DATE, "") == todayKey()) return false
        if (nextCustomMillis(ctx) > System.currentTimeMillis()) return true
        if (isTaken(ctx, todayKey())) return false
        return true
    }

    /** 用户手动关掉 / 划掉守护通知：记下当天，立刻撤掉通知与守护服务，当天不再自动贴回。 */
    fun onGuardDismissed(ctx: Context) {
        prefs(ctx).edit().putString(KEY_GUARD_MUTED_DATE, todayKey()).apply()
        MedicineGuardService.stopQuiet(ctx)
    }

    fun hour(ctx: Context): Int = prefs(ctx).getInt(KEY_HOUR, 9)
    fun minute(ctx: Context): Int = prefs(ctx).getInt(KEY_MINUTE, 0)

    fun timeText(ctx: Context): String =
        String.format(Locale.getDefault(), "%02d:%02d", hour(ctx), minute(ctx))

    fun timesPerDay(ctx: Context): Int =
        prefs(ctx).getInt(KEY_TIMES_PER_DAY, 1).coerceIn(1, 4)

    fun setTimesPerDay(ctx: Context, n: Int) {
        val nn = n.coerceIn(1, 4)
        prefs(ctx).edit().putInt(KEY_TIMES_PER_DAY, nn).apply()
        regenerateDosePlan(ctx, nn)
        schedule(ctx)
        syncMedicineNotification(ctx)
    }

    /** 重新生成「每天 N 次」的均匀时刻表（以首剂时间铺底）与默认服药时机（间隔固定服）。 */
    private fun regenerateDosePlan(ctx: Context, n: Int) {
        val base = hour(ctx) * 60 + minute(ctx)
        val gen = (0 until n).map { i ->
            val tot = (base + i * (1440 / n)) % 1440
            (tot / 60) to (tot % 60)
        }
        setDoseTimes(ctx, gen)
        prefs(ctx).edit().putString(KEY_DOSE_CONTEXTS, (0 until n).joinToString(",") { "6" }).apply()
    }

    /** 读取各次服药时刻（存储优先；缺失则按均匀铺开生成并落盘）。 */
    fun getDoseTimesList(ctx: Context): List<Pair<Int, Int>> {
        val n = timesPerDay(ctx)
        val raw = prefs(ctx).getString(KEY_DOSE_TIMES, "") ?: ""
        val list = if (raw.isBlank()) emptyList() else raw.split(",").mapNotNull { seg ->
            val parts = seg.split(":")
            if (parts.size == 2) parts[0].toIntOrNull() to parts[1].toIntOrNull() else null
        }.filter { it.first != null && it.second != null }.map { (h, m) -> (h ?: 0) to (m ?: 0) }
        if (list.size == n) return list
        val base = hour(ctx) * 60 + minute(ctx)
        val gen = (0 until n).map { i ->
            val tot = (base + i * (1440 / n)) % 1440
            (tot / 60) to (tot % 60)
        }
        setDoseTimes(ctx, gen)
        return gen
    }

    private fun setDoseTimes(ctx: Context, list: List<Pair<Int, Int>>) {
        val str = list.joinToString(",") { "%02d:%02d".format(Locale.getDefault(), it.first, it.second) }
        prefs(ctx).edit().putString(KEY_DOSE_TIMES, str).apply()
    }

    /** 修改某一次（index）的服药时刻，并同步首剂时间（index=0 时）。 */
    fun setDoseTime(ctx: Context, index: Int, h: Int, m: Int) {
        val list = getDoseTimesList(ctx).toMutableList()
        while (list.size <= index) list.add(0 to 0)
        list[index] = h.coerceIn(0, 23) to m.coerceIn(0, 59)
        setDoseTimes(ctx, list)
        if (index == 0) prefs(ctx).edit().putInt(KEY_HOUR, h).putInt(KEY_MINUTE, m).apply()
        schedule(ctx)
        syncMedicineNotification(ctx)
    }

    /** 读取某次服药时机索引（默认间隔固定服=6）。 */
    fun doseContextOf(ctx: Context, index: Int): Int {
        val raw = prefs(ctx).getString(KEY_DOSE_CONTEXTS, "") ?: ""
        return raw.split(",").getOrNull(index)?.toIntOrNull() ?: 6
    }

    fun doseContextLabel(ctx: Context, index: Int): String =
        DOSE_CONTEXTS.getOrElse(doseContextOf(ctx, index)) { DOSE_CONTEXTS[6] }

    /** 修改某次服药时机索引。 */
    fun setDoseContext(ctx: Context, index: Int, ctxIndex: Int) {
        val n = timesPerDay(ctx)
        val arr = (0 until n).map { doseContextOf(ctx, it) }.toMutableList()
        while (arr.size <= index) arr.add(6)
        arr[index] = ctxIndex.coerceIn(0, DOSE_CONTEXTS.size - 1)
        prefs(ctx).edit().putString(KEY_DOSE_CONTEXTS, arr.joinToString(",")).apply()
        schedule(ctx)
        syncMedicineNotification(ctx)
    }

    /** 一次性保存全部各次的时刻与服药时机，并刷新闹钟与常驻通知。 */
    fun applyDosePlan(ctx: Context, times: List<Pair<Int, Int>>, ctxIdx: List<Int>) {
        setDoseTimes(ctx, times)
        if (times.isNotEmpty())
            prefs(ctx).edit().putInt(KEY_HOUR, times[0].first).putInt(KEY_MINUTE, times[0].second).apply()
        prefs(ctx).edit().putString(KEY_DOSE_CONTEXTS, ctxIdx.joinToString(",")).apply()
        schedule(ctx)
        syncMedicineNotification(ctx)
    }

    /** 今天各次服药时刻，按服药次序（第 1 次、第 2 次……）排列；取自存储，可逐次自行调整。 */
    fun doseTimes(ctx: Context): List<Pair<Int, Int>> = getDoseTimesList(ctx)

    /** 今天各次服药的毫秒值（与 doseTimes 顺序一致）。 */
    private fun todayDoseMillis(ctx: Context): List<Long> {
        val baseDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return doseTimes(ctx).map { (h, m) -> baseDay + (h * 60 + m) * 60_000L }
    }

    /**
     * v1.0.0.121：今天第一剂吃药的毫秒时刻。
     * 「今日未吃药」常驻提醒只在这个时刻到达后才挂；未到点（含零点刚过）一律不挂。
     * 多剂时取最早一剂——第一剂都没到，谈不上「今日未吃药」。
     */
    private fun firstDoseMillisToday(ctx: Context): Long = todayDoseMillis(ctx).minOrNull()
        ?: Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour(ctx))
            set(Calendar.MINUTE, minute(ctx))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** 第 i 次服药的标记（① / ② / ③ / ④），在日历与提醒里区分不同次数。 */
    fun doseMarker(i: Int): String = arrayOf("①", "②", "③", "④").getOrElse(i) { "${i + 1}." }

    /** 第 i 次服药的颜色：亮蓝 / 橙 / 绿 / 紫，肉眼可区分。 */
    fun doseColor(i: Int): Int =
        intArrayOf(0xFF5AC8FA.toInt(), 0xFFFF9F0A.toInt(), 0xFF30D158.toInt(), 0xFFBF5AF2.toInt())
            .getOrElse(i) { 0xFF9AA0B5.toInt() }

    /** 把「每天 N 次」的时刻拼成可读串，含次数标记与服药时机，如「① 09:00 空腹服 ② 21:00 睡前服」。 */
    fun doseScheduleText(ctx: Context): String =
        doseTimes(ctx).mapIndexed { i, (h, m) ->
            "${doseMarker(i)} ${String.format(Locale.getDefault(), "%02d:%02d", h, m)} ${doseContextLabel(ctx, i)}"
        }.joinToString(" ")

    /** 同上，但每个时刻按次数上色、其后附上服药时机（浅灰），用于 TextView / 对话框富文本。 */
    fun doseScheduleSpannable(ctx: Context): SpannableString {
        val times = doseTimes(ctx)
        val sb = StringBuilder()
        val spans = ArrayList<Pair<Int, Int>>()
        val ctxSpans = ArrayList<Pair<Int, Int>>()
        times.forEachIndexed { i, (h, m) ->
            if (i > 0) sb.append("   ")
            val start = sb.length
            sb.append(doseMarker(i)).append(' ')
                .append(String.format(Locale.getDefault(), "%02d:%02d", h, m))
            spans.add(start to sb.length)
            val ctxStart = sb.length + 1
            sb.append(' ').append(doseContextLabel(ctx, i))
            ctxSpans.add(ctxStart to sb.length)
        }
        val ss = SpannableString(sb.toString())
        spans.forEachIndexed { i, (s, e) ->
            ss.setSpan(
                ForegroundColorSpan(doseColor(i)), s, e,
                SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        ctxSpans.forEach { (s, e) ->
            ss.setSpan(
                ForegroundColorSpan(0xFFC6D5EF.toInt()), s, e,
                SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return ss
    }

    fun setEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) {
            schedule(ctx)
            // 开启的同时把守护前台服务拉起来：这一步在 Activity 里调用，是 Android 12+
            // 明确允许启动前台服务的时机；之后即使划掉卡片，闹钟也还在。
            MedicineGuardService.start(ctx)
            syncMedicineNotification(ctx)
        } else cancel(ctx)
    }

    fun setTime(ctx: Context, hour: Int, minute: Int) {
        prefs(ctx).edit().putInt(KEY_HOUR, hour).putInt(KEY_MINUTE, minute).apply()
        schedule(ctx)
        syncMedicineNotification(ctx)
    }

    // ---------------- 吃药记录 ----------------

    /** 已吃药时间的日期段：2026年11月22日。 */
    private fun takenDateFormat(): SimpleDateFormat =
        SimpleDateFormat("yyyy'年'MM'月'dd'日'", Locale.getDefault())

    /** 已吃药时间的时刻段：15时:56分:22秒。 */
    private fun takenClockFormat(): SimpleDateFormat =
        SimpleDateFormat("HH'时':mm'分':ss'秒'", Locale.getDefault())

    /** v204：当前时刻的完整中文格式，补记确认框用它明确告诉用户「补记时间为当前时间」。 */
    fun currentTimeText(): String = formatTakenTime(Calendar.getInstance())

    /** 统一的「yyyy年MM月dd日 星期x HH时:mm分:ss秒」拼装，日历、状态行与提示框共用一处。 */
    private fun formatTakenTime(cal: Calendar): String {
        val date = takenDateFormat().format(cal.time)
        val weekday = TargetTimeText.weekdayOf(cal.timeInMillis)
        val clock = takenClockFormat().format(cal.time)
        return if (weekday.isEmpty()) "$date $clock" else "$date $weekday $clock"
    }

    /**
     * 某一天「已吃药」的具体时刻文本（v203 起带星期几）。
     * 时间戳记的是写下这条记录的那一刻；补记以前的日子时日期按记录那天的 key 显示、
     * 时分秒用实际记录时刻，星期也按记录那天的年月日推算（不会串成今天），不伪造历史时刻。
     * 统一格式：2026年11月22日 星期日 15时:56分:22秒。
     * 中文星期走 TargetTimeText 的那份表（日/一/二/三/四/五/六），不受系统语言影响。
     * 升级前的旧记录只存了日期、没有时间戳，返回空串。
     */
    fun takenTimeText(ctx: Context, key: String = todayKey()): String {
        val t = prefs(ctx).getLong(KEY_TAKEN_AT_PREFIX + key, 0L)
        if (t <= 0L) return ""
        val cal = Calendar.getInstance()
        cal.timeInMillis = t
        val p = key.split("-")
        if (p.size == 3) {
            p[0].toIntOrNull()?.let { cal.set(Calendar.YEAR, it) }
            p[1].toIntOrNull()?.let { cal.set(Calendar.MONTH, it - 1) }
            p[2].toIntOrNull()?.let { cal.set(Calendar.DAY_OF_MONTH, it) }
        }
        // v203：日期 + 中文星期 + 时刻，三段拼成「xx年xx月xx日 星期x xx时:xx分:xx秒」
        return formatTakenTime(cal)
    }

    /** 记录键统一为「yyyy-MM-dd」。 */
    fun keyFormat(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    fun keyOf(cal: Calendar): String = keyFormat().format(cal.time)
    fun todayKey(): String = keyFormat().format(Date())

    /** getStringSet 返回的是内部实例，必须复制后再改，否则改动不会落盘。 */
    fun takenKeys(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_TAKEN, emptySet()) ?: emptySet()

    /**
     * v204：哪些天是「补记」的。日历里点日期格子补记的会登记进来；
     * 通知上点「已吃药」、吃药日历底部「今天已吃药」按钮写下的都是正常记录，不在集合里。
     * 升级前的老记录没有这个标记，一律按正常记录显示。
     */
    fun makeupKeys(ctx: Context): Set<String> =
        LinkedHashSet(prefs(ctx).getStringSet(KEY_MAKEUP, emptySet()) ?: emptySet())

    fun isMakeup(ctx: Context, key: String = todayKey()): Boolean = makeupKeys(ctx).contains(key)

    fun isTaken(ctx: Context, key: String = todayKey()): Boolean = takenKeys(ctx).contains(key)
    fun takenCount(ctx: Context): Int = takenKeys(ctx).size

    /** v1.0.0.72：某天记录的精确毫秒戳（云端备份 / 恢复用；0 = 旧记录只有日期）。 */
    fun takenTimeMillis(ctx: Context, key: String): Long =
        prefs(ctx).getLong(KEY_TAKEN_AT_PREFIX + key, 0L)

    /**
     * v1.0.0.72：整份吃药记录落盘（从云端恢复时用）。
     * 先把本地所有 taken_at_* 清干净再写云端快照，保证撤销过的日子不会残留旧时间戳。
     * 不在这里动通知 / 闹钟：恢复是纯数据操作，守护通知按「今天是否已吃」自行判断。
     */
    fun restoreRecords(
        ctx: Context,
        taken: Collection<String>,
        makeup: Collection<String>,
        takenAt: Map<String, Long>
    ) {
        val takenCopy = LinkedHashSet(taken.filter { it.isNotBlank() })
        val mkCopy = LinkedHashSet(makeup.filter { takenCopy.contains(it) })
        val e = prefs(ctx).edit()
            .putStringSet(KEY_TAKEN, takenCopy)
            .putStringSet(KEY_MAKEUP, mkCopy)
        val old = HashSet(takenKeys(ctx))
        prefs(ctx).all.keys.forEach { k ->
            if (k.startsWith(KEY_TAKEN_AT_PREFIX)) old.add(k.removePrefix(KEY_TAKEN_AT_PREFIX))
        }
        for (k in old) e.remove(KEY_TAKEN_AT_PREFIX + k)
        for ((k, v) in takenAt) {
            if (v > 0L && takenCopy.contains(k)) e.putLong(KEY_TAKEN_AT_PREFIX + k, v)
        }
        e.apply()
    }

    /**
     * 写入 / 撤销某一天的记录（默认今天）。
     *
     * @param makeup 由吃药日历点日期格子「补记」时为 true：记下补记标志，
     *               日历格子与本月记录都会标上「补记」，与当天的正常记录区分。
     *               补记的时间戳仍是**当前时间**（System.currentTimeMillis()），
     *               日期按 key 显示、时分秒用实际记录时刻，不伪造历史时刻。
     */
    fun setTaken(ctx: Context, taken: Boolean, key: String = todayKey(), makeup: Boolean = false) {
        val set = LinkedHashSet(takenKeys(ctx))
        if (taken) set.add(key) else set.remove(key)
        val mk = LinkedHashSet(makeupKeys(ctx))
        if (taken && makeup) mk.add(key) else mk.remove(key)
        val e = prefs(ctx).edit()
            .putStringSet(KEY_TAKEN, set)
            .putStringSet(KEY_MAKEUP, mk)
        // v1.0.0.65：记下「已吃药」的精确时刻（含秒）；撤销记录时一并清掉
        if (taken) e.putLong(KEY_TAKEN_AT_PREFIX + key, System.currentTimeMillis())
        else e.remove(KEY_TAKEN_AT_PREFIX + key)
        e.apply()
        // v198：当日记录一落地就同步守护通知 —— 已吃药 → 立刻撤掉「吃药提醒守护中」
        // 并停掉守护服务；撤销记录 → 按 shouldShowGuard() 决定是否把守护拉回来。
        // 闹钟始终独立挂在 AlarmManager 上，不受影响。
        if (key == todayKey()) {
            if (taken) {
                MedicineGuardService.stopQuiet(ctx)
                // v1.0.0.118：点了「今天已吃药」就把「今日未吃药」常驻提醒和到点闹钟条一起收掉
                cancelResidentNotification(ctx)
                cancelNotification(ctx)
            } else {
                try {
                    MedicineGuardService.start(ctx)
                } catch (e: Throwable) {
                    // 后台启动前台服务可能被系统拦下，忽略即可
                }
                // 撤销今天的记录后，常驻提醒要立刻贴回来（零点短抑制窗口内除外）
                try {
                    syncMedicineNotification(ctx)
                } catch (e: Throwable) {
                    // 忽略
                }
            }
        }
        // v1.0.0.75：不再随记录变动自动覆盖云端；只有点「备份记录」并确认才新建一份备份
    }

    private fun notifiedDoses(ctx: Context): MutableSet<String> =
        LinkedHashSet(prefs(ctx).getStringSet(KEY_NOTIFIED_DOSES, emptySet()) ?: emptySet())

    private fun isDoseNotified(ctx: Context, date: String, i: Int): Boolean =
        notifiedDoses(ctx).contains("$date#$i")

    private fun markDoseNotified(ctx: Context, date: String, i: Int) {
        val set = notifiedDoses(ctx)
        set.add("$date#$i")
        prefs(ctx).edit()
            .putStringSet(KEY_NOTIFIED_DOSES, set)
            .putLong(KEY_LAST_NOTIFY_TIME, System.currentTimeMillis())
            .apply()
    }

    // ---------------- 闹钟：三路冗余 ----------------

    /**
     * 下一次响铃时刻：
     * - 用户手动改过「下次提醒」且还没到 → 用那个时刻；
     * - 否则按每天固定时刻推算（过了今天的设定时间就顺延到明天）。
     *
     * 注意：**这里必须保持纯推算、不能有副作用**。以前「手动时刻已过就顺手清掉」写在
     * 这儿，而后台巡检每趟都会先调它重挂闹钟 —— 手动设定的时间被提前作废，
     * 后面的补发判定就再也认不出「用户手动改的那一次到期了」，于是整条兜底链都失效。
     * 作废统一交给 maybeNotify()：提醒真的发出去（或彻底没戏）之后才清。
     */
    fun nextTriggerMillis(ctx: Context): Long {
        val custom = nextCustomMillis(ctx)
        val now = System.currentTimeMillis()
        if (custom > now) return custom
        var best = Long.MAX_VALUE
        for (t in todayDoseMillis(ctx)) {
            val cand = if (t > now) t else t + 24 * 60 * 60 * 1000L
            if (cand < best) best = cand
        }
        return best
    }

    // ---------------- 手动指定「下一次提醒」 ----------------

    /** 手动设定的下一次提醒时刻（0 = 未设定）。 */
    fun nextCustomMillis(ctx: Context): Long = prefs(ctx).getLong(KEY_NEXT_CUSTOM, 0L)

    /** 当前「下次提醒」是不是用户手动改出来的。 */
    fun nextIsCustom(ctx: Context): Boolean = nextCustomMillis(ctx) > System.currentTimeMillis()

    /** 手动指定下一次提醒时刻，立刻按新时间重新挂载闹钟。 */
    fun setNextCustom(ctx: Context, millis: Long) {
        prefs(ctx).edit().putLong(KEY_NEXT_CUSTOM, millis).apply()
        schedule(ctx)
        syncMedicineNotification(ctx)
    }

    /** 取消手动设定，恢复「每天固定时刻」。 */
    fun clearNextCustom(ctx: Context) {
        prefs(ctx).edit().putLong(KEY_NEXT_CUSTOM, 0L).apply()
    }

    /** 今天设定时刻的毫秒值（不管过没过）。 */
    private fun todayTriggerMillis(ctx: Context): Long =
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour(ctx))
            set(Calendar.MINUTE, minute(ctx))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** 排下一次提醒（对外入口）。 */
    fun schedule(ctx: Context) {
        if (!isEnabled(ctx)) {
            cancel(ctx)
            return
        }
        ensureAlarms(ctx)
    }

    /**
     * 真正挂载：系统闹钟（主）+ 每天重复闹钟（备）+ JobScheduler 巡检（兜底）。
     * 重复调用是安全的 —— 只是用同一个 PendingIntent 覆盖旧闹钟。
     */
    private fun ensureAlarms(ctx: Context) {
        val trigger = nextTriggerMillis(ctx)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = alarmPi(ctx)

        // ⓪ 每一剂各自挂一条 setAlarmClock：这是「无法及时收到」的关键修复。
        //     旧实现只挂「最近的一剂」，后面全部围绕这一个点；一旦这一路被系统丢掉或
        //     推迟到 Doze 维护窗口，当天后面的剂次就再也没机会挂上了。现在未来 24 小时
        //     内的每一剂都有独立的系统级闹钟（与系统闹钟同一通路，能穿透 Doze），互不依赖。
        //     用户手动改过「下次提醒」时保持原行为，只走主路，避免多响一次。
        if (nextCustomMillis(ctx) <= System.currentTimeMillis()) {
            try {
                val nowDose = System.currentTimeMillis()
                val doses = todayDoseMillis(ctx)
                for (i in doses.indices) {
                    val t0 = doses[i]
                    val t = if (t0 > nowDose) t0 else t0 + 24 * 60 * 60 * 1000L
                    if (t - nowDose > 24 * 60 * 60 * 1000L) continue
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        am.setAlarmClock(AlarmManager.AlarmClockInfo(t, showPi(ctx)), dosePi(ctx, i))
                    } else {
                        am.set(AlarmManager.RTC_WAKEUP, t, dosePi(ctx, i))
                    }
                }
            } catch (e: Throwable) {
                // 个别 ROM 限制闹钟数量时，主路与其余各路仍然在
            }
        }

        // ① 系统闹钟：优先级最高，Doze 也能按时唤起，且不需要精确闹钟权限
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, showPi(ctx)), pi)
            } else {
                am.set(AlarmManager.RTC_WAKEUP, trigger, pi)
            }
        } catch (e: Throwable) {
            try {
                // 退而求其次：精确闹钟（Android 12+ 需要权限，没权限会抛异常）
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, trigger, pi)
                }
            } catch (e2: Throwable) {
                // 两条精确路都走不通，下面的重复闹钟 + 守护闹钟一定还在
            }
        }

        // ② 精确闹钟：与 ① 同一时刻，走 allowWhileIdle，Doze 下也能在维护窗口里被唤起
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, trigger, exactPi(ctx)
                )
            }
        } catch (e: Throwable) {
            // 没有精确闹钟权限会被拦下，还有另外三路
        }

        // ③ 每天重复的非精确闹钟：不依赖精确闹钟权限，也不容易被 ROM 当成「精确闹钟」拦下。
        //    它与 ①② 同一天都会触发，但 maybeNotify() 保证一天只发一次通知。
        //    备路**始终保留**：以前这里写着「主路成功就撤掉备路」，紧接着又原样挂上，
        //    自相矛盾；ROM 把主路清掉时，这条备路往往是唯一的兜底。
        try {
            am.setRepeating(
                AlarmManager.RTC_WAKEUP, trigger, AlarmManager.INTERVAL_DAY, backupPi(ctx)
            )
        } catch (e: Throwable) {
            // 忽略
        }

        // ④ 补响：主路万一被系统推迟或丢掉，到点后 2 分钟、30 分钟各再试一次。
        //    走的是同一个 action，maybeNotify() 保证一天只发一条通知，不会重复打扰。
        try {
            am.cancel(retry1Pi(ctx))
            setExactCompat(am, trigger + 2 * 60 * 1000L, retry1Pi(ctx))
        } catch (e: Throwable) {
            // 忽略
        }
        try {
            am.cancel(retry2Pi(ctx))
            setExactCompat(am, trigger + 30 * 60 * 1000L, retry2Pi(ctx))
        } catch (e: Throwable) {
            // 忽略
        }

        // ⑤ JobScheduler 巡检：闹钟被清掉时补挂、错过就补发
        MedicineCheckJobService.schedule(ctx)

        // ⑥ 每小时守护闹钟：只要还有任意一路闹钟活着，1 小时内就能把全链路自愈回来
        //    （onAlarm → schedule → 重挂全部闹钟 + 巡检 + 确认守护服务在跑）。
        //    maybeNotify() 按「今天该响的剂次」去重，每小时触发不会变成每小时打扰。
        //    起点固定取下一个整点，避免每次重挂都把周期往后推。
        try {
            val nextHour = Calendar.getInstance().apply {
                add(Calendar.HOUR_OF_DAY, 1)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            am.setRepeating(
                AlarmManager.RTC_WAKEUP, nextHour, AlarmManager.INTERVAL_HOUR, watchdogPi(ctx)
            )
        } catch (e: Throwable) {
            // 忽略
        }

        // ⑦ 精确守护：上面的 setRepeating 在 Doze 下会被推迟到维护窗口，只能算「最后兜底」。
        //    这条 setAlarmClock 挂到下一个整点 / 半点，能真正穿透 Doze；每响一趟 onAlarm
        //    都会重挂全链路并重排下一趟，于是每 30 分钟都有一次确定性的自愈机会。
        //    maybeNotify() 按剂次去重，不会变成每半小时打扰一次。
        try {
            val nextHalf = Calendar.getInstance().apply {
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (get(Calendar.MINUTE) < 30) {
                    set(Calendar.MINUTE, 30)
                } else {
                    add(Calendar.HOUR_OF_DAY, 1)
                    set(Calendar.MINUTE, 0)
                }
            }.timeInMillis
            am.setAlarmClock(
                AlarmManager.AlarmClockInfo(nextHalf, showPi(ctx)), watchdogExactPi(ctx)
            )
        } catch (e: Throwable) {
            try {
                setExactCompat(am, System.currentTimeMillis() + 30 * 60 * 1000L, watchdogExactPi(ctx))
            } catch (e2: Throwable) {
                // 忽略
            }
        }

        // ⑧ v1.0.0.118：每天零点单独挂一条闹钟，只收掉昨天的常驻提醒，不在这里重贴
        scheduleMidnightCancel(ctx)

        try {
            prefs(ctx).edit().putLong(KEY_LAST_SCHEDULE, System.currentTimeMillis()).apply()
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /** 闹钟响了：先把下一次排上（幂等），再发通知；手动改的那次由 maybeNotify 兑现后再作废。
     *  顺手确认守护服务还活着 —— 每小时守护闹钟、补响、备路都会经过这里，
     *  于是任何一路活着就能把整条链路自愈回来。 */
    fun onAlarm(ctx: Context) {
        if (!isEnabled(ctx)) {
            cancel(ctx)
            return
        }
        schedule(ctx)
        MedicineGuardService.start(ctx)
        maybeNotify(ctx)
        syncMedicineNotification(ctx)
    }

    /** JobScheduler 巡检：补挂闹钟 + 错过就补发 + 确认守护服务在跑。 */
    fun onPeriodicCheck(ctx: Context) {
        if (!isEnabled(ctx)) return
        ensureAlarms(ctx)
        MedicineGuardService.start(ctx)
        maybeNotify(ctx)
        syncMedicineNotification(ctx)
    }

    /**
     * 系统事件（亮屏 / 解锁 / 充电 / 改时间）一到就跑的自愈入口：
     * 划掉卡片后本包的闹钟可能被系统全部清掉，这些高频系统事件是第三方 App 唯一
     * 还能被叫醒的机会 —— 每次都把全链路重挂一遍，并补发漏掉的剂次。
     *
     * 与 [onPeriodicCheck] 的区别：这里**不**拉前台服务（服务本来就在跑，或此时从
     * 广播启动前台服务会被 Android 12+ 拒绝），只重挂闹钟，开销更小、不会自激。
     */
    fun onRescue(ctx: Context) {
        if (!isEnabled(ctx)) return
        try {
            ensureAlarms(ctx)
        } catch (e: Throwable) {
            // 忽略
        }
        try {
            maybeNotify(ctx)
        } catch (e: Throwable) {
            // 忽略
        }
        try {
            syncMedicineNotification(ctx)
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /**
     * 打开 App 时补一次：今天该提醒的时刻已经过了、却又没提醒过（关机、闹钟被清、
     * 系统推迟等），立刻补一条通知，免得整天都不响。Activity 在前台，也正是拉起
     * 守护前台服务最稳妥的时机。
     */
    fun catchUp(ctx: Context) {
        if (!isEnabled(ctx)) return
        schedule(ctx)
        MedicineGuardService.start(ctx)
        maybeNotify(ctx)
        syncMedicineNotification(ctx)
    }

    /**
     * 到点才发通知，每天按设定次数分别提醒（每剂一天最多一次）。
     *
     * 唯一例外：**用户手动指定的「下一次提醒」到期时无条件提醒一次** ——
     * 「今天已提醒过」「今天已记过「已吃药」」都不拦。改时间就是为了再收一次，
     * 若被去重逻辑吞掉，表现出来就是「改了下次提醒时间，退出软件后反倒收不到了」。
     *
     * @param force 无视一切直接发（「测试提醒」用，不写去重标记）。
     */
    fun maybeNotify(ctx: Context, force: Boolean = false) {
        if (!force && !isEnabled(ctx)) return
        val now = System.currentTimeMillis()
        val today = todayKey()
        val custom = nextCustomMillis(ctx)
        val customDue = custom > 0L && now >= custom   // 手动指定的那一次到期了
        var late = false
        var doseIndex = -1
        if (!force) {
            if (customDue) {
                late = now - custom > 5 * 60 * 1000L
            } else {
                if (isTaken(ctx, today)) return          // 今天已经点了「已吃药」，不再打扰
                doseIndex = dueDoseIndex(ctx, now)
                if (doseIndex < 0) return                // 现在没有该响的剂次
                late = now - todayDoseMillis(ctx)[doseIndex] > 5 * 60 * 1000L
            }
        } else {
            // 测试提醒：展示最近一次还没过的剂次，找不到就用第 1 剂
            val doses = todayDoseMillis(ctx)
            doseIndex = doses.indexOfFirst { it > now }
            if (doseIndex < 0) doseIndex = 0
        }
        if (!UpdateNotifier.hasPermission(ctx)) {
            // 以前这里静默 return，自检页完全看不出「到点了却被权限拦下」。
            // 留个时间戳，用户一眼能分清「压根没响」和「响了被系统吞掉」。
            try {
                prefs(ctx).edit().putLong(KEY_LAST_BLOCKED, now).apply()
            } catch (e: Throwable) {
                // 忽略
            }
            android.util.Log.w("MedicineReminder", "maybeNotify: 没有通知权限，已跳过")
            if (customDue) {
                clearNextCustom(ctx)
                schedule(ctx)
            }
            return
        }
        if (notifyNow(ctx, doseIndex, late)) {
            if (!force) {
                if (customDue || (custom > 0L && custom <= now)) {
                    clearNextCustom(ctx)                 // 手动指定的那次已兑现，回到每天固定时刻
                } else if (doseIndex >= 0) {
                    markDoseNotified(ctx, today, doseIndex)
                }
                schedule(ctx)
            } else {
                prefs(ctx).edit().putLong(KEY_LAST_NOTIFY_TIME, now).apply()
            }
        }
    }

    /**
     * 找出「现在应当响」的那一剂：今天该时刻已过、今天尚未提醒过、且在迟到窗口内。
     * 太早（未来）不响；漏掉太久（超过窗口）先静默标记为已提醒，避免补发骚扰。
     */
    private fun dueDoseIndex(ctx: Context, now: Long): Int {
        val date = todayKey()
        val doses = todayDoseMillis(ctx)
        for (i in doses.indices) {
            if (isDoseNotified(ctx, date, i)) continue
            val t = doses[i]
            if (now >= t) {
                if (now - t <= LATE_WINDOW) return i
                markDoseNotified(ctx, date, i)   // 漏掉的太早一剂：静默记掉，不再补
            }
        }
        return -1
    }

    /**
     * 守护服务被划掉卡片 / 销毁时的最后一搏：立即把全部闹钟重挂一遍，并排一个
     * 1.5 秒后的系统闹钟把守护服务重新拉起来。
     *
     * 这里**不直接**启动前台服务：进程正在被清理，Android 12+ 会拦下后台启动前台服务。
     * 交给 AlarmManager 的复活广播去做，成功率高得多；即便服务拉不起来，闹钟也已经
     * 挂好了，到点照样由 MedicineAlarmReceiver 发通知。
     */
    fun onGuardRevive(ctx: Context) {
        if (!isEnabled(ctx)) return
        try {
            ensureAlarms(ctx)
        } catch (e: Throwable) {
            // 忽略
        }
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val at = System.currentTimeMillis() + 1500L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(at, showPi(ctx)), revivePi(ctx))
            } else {
                am.set(AlarmManager.RTC_WAKEUP, at, revivePi(ctx))
            }
        } catch (e: Throwable) {
            try {
                (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                    .set(
                        AlarmManager.RTC_WAKEUP,
                        System.currentTimeMillis() + 1500L,
                        revivePi(ctx)
                    )
            } catch (e2: Throwable) {
                // 忽略
            }
        }
    }

    /** 复活闹钟响了：重挂闹钟 + 把守护服务拉回来 + 刷新状态通知。 */
    fun onRevive(ctx: Context) {
        if (!isEnabled(ctx)) return
        schedule(ctx)
        MedicineGuardService.start(ctx)
        syncMedicineNotification(ctx)
    }

    /**
     * v1.0.0.118：零点闹钟 / DATE_CHANGED 到了 —— 只收掉昨天的常驻提醒。
     *
     * 这里刻意不调 syncMedicineNotification()：守护服务 / 亮屏自愈同一秒就会把它重贴回来，
     * 用户就看不到「零点自动消失」。先记一个短暂抑制时间戳，再交给后续正常自愈路径
     * 按新的一天重贴；抑制窗口内任何刷新都只会保持收起。
     */
    fun onMidnight(ctx: Context) {
        try {
            prefs(ctx).edit()
                .putLong(KEY_RESIDENT_SUPPRESSED_AT, System.currentTimeMillis())
                .apply()
        } catch (e: Throwable) {
            // 忽略
        }
        cancelResidentNotification(ctx)
        scheduleMidnightCancel(ctx)
    }

    /** 系统跨天广播：先按零点逻辑收起旧通知，再重挂全链路，但不立刻重贴常驻条。 */
    fun onDateChanged(ctx: Context) {
        onMidnight(ctx)
        if (!isEnabled(ctx)) return
        try {
            ensureAlarms(ctx)
        } catch (e: Throwable) {
            // 忽略
        }
        try {
            MedicineGuardService.start(ctx)
        } catch (e: Throwable) {
            // 后台启动前台服务可能被系统拦下，忽略即可
        }
        // 抑制窗口内这次同步只会保持收起；过了窗口再由亮屏 / 开 App 等事件重贴
        try {
            syncMedicineNotification(ctx)
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /** 把「零点收起常驻提醒」闹钟挂到下一个本地 00:00；重复调用只覆盖同一条。 */
    private fun scheduleMidnightCancel(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!isEnabled(ctx)) {
            try {
                am.cancel(midnightPi(ctx))
            } catch (e: Throwable) {
                // 忽略
            }
            return
        }
        val nextMidnight = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                am.setAlarmClock(
                    AlarmManager.AlarmClockInfo(nextMidnight, showPi(ctx)),
                    midnightPi(ctx)
                )
            } else {
                am.set(AlarmManager.RTC_WAKEUP, nextMidnight, midnightPi(ctx))
            }
        } catch (e: Throwable) {
            try {
                setExactCompat(am, nextMidnight, midnightPi(ctx))
            } catch (e2: Throwable) {
                // 忽略
            }
        }
    }

    /** 每小时守护闹钟：与主路同一个 action，onAlarm 会重挂全链路，maybeNotify 会去重。 */
    /** 第 i 剂独立的系统级闹钟（请求码互不冲突，不会互相覆盖）。 */
    private fun dosePi(ctx: Context, i: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_DOSE_BASE + i,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_ALARM),
        piFlags()
    )

    /** 每 30 分钟一趟的精确守护闹钟。 */
    private fun watchdogExactPi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_WATCHDOG_EXACT,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_ALARM),
        piFlags()
    )

    /**
     * 尽量用能穿透 Doze 的精确闹钟；拿不到「精确闹钟」权限的机型自动退回普通 set，
     * 保证补响这条路不会因为一句异常就整个消失。
     */
    private fun setExactCompat(am: AlarmManager, at: Long, pi: PendingIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                return
            } catch (e: Throwable) {
                // 落到下面的普通 set
            }
        }
        am.set(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun watchdogPi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_ALARM_WATCHDOG,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_ALARM),
        piFlags()
    )

    /** 复活闹钟：划掉卡片 / 服务被销毁后触发 ACTION_REVIVE。 */
    private fun revivePi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_REVIVE,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_REVIVE),
        piFlags()
    )

    /** v1.0.0.118 零点闹钟：只收掉昨天的常驻提醒，不重启整条提醒链。 */
    private fun midnightPi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_MIDNIGHT_CANCEL,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_MIDNIGHT_CANCEL),
        piFlags()
    )

    /** 自检页：守护服务是否正在运行。 */
    fun guardStatusText(ctx: Context): String = when {
        !shouldShowGuard(ctx) -> "守护服务：今日已收起（当天已吃药或手动关过，次日自动恢复）"
        MedicineGuardService.isRunning(ctx) -> "守护服务：运行中（划掉应用卡片也能提醒）"
        else -> "守护服务：未运行（重新打开一次应用就会自动拉起）"
    }

    /** 自检页：上次「到点了却因为没有通知权限被拦下」的时刻；没被拦过返回空串。 */
    fun lastBlockedText(ctx: Context): String {
        val t = prefs(ctx).getLong(KEY_LAST_BLOCKED, 0L)
        if (t <= 0L) return ""
        return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(t))
    }

    fun cancel(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(alarmPi(ctx))
            am.cancel(backupPi(ctx))
            am.cancel(exactPi(ctx))
            am.cancel(retry1Pi(ctx))
            am.cancel(retry2Pi(ctx))
            am.cancel(watchdogPi(ctx))
            am.cancel(watchdogExactPi(ctx))
            am.cancel(revivePi(ctx))
            for (i in doseTimes(ctx).indices) am.cancel(dosePi(ctx, i))
        } catch (e: Throwable) {
            // 忽略
        }
        MedicineCheckJobService.cancel(ctx)
        MedicineGuardService.stop(ctx)
        cancelNotification(ctx)
        cancelStatusNotification(ctx)
        cancelResidentNotification(ctx)
        try {
            (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(midnightPi(ctx))
        } catch (e: Throwable) {
            // 忽略
        }
    }

    private fun piFlags(): Int = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)

    private fun alarmPi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_ALARM,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_ALARM),
        piFlags()
    )

    private fun backupPi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_ALARM_BACKUP,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_ALARM),
        piFlags()
    )

    private fun exactPi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_ALARM_EXACT,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_ALARM),
        piFlags()
    )

    private fun retry1Pi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_ALARM_RETRY1,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_ALARM),
        piFlags()
    )

    private fun retry2Pi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_ALARM_RETRY2,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_ALARM),
        piFlags()
    )

    /** 状态栏闹钟图标被点时的去向（回主界面）。 */
    private fun showPi(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, REQ_ALARM_SHOW,
        Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        piFlags()
    )

    private fun takenPi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_TAKEN,
        Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_TAKEN),
        piFlags()
    )

    // ---------------- 通知 ----------------

    /** 到点发通知：点本体进吃药日历，点「已吃药」直接记录今天。 */
    fun notifyNow(ctx: Context, doseIndex: Int = -1, late: Boolean = false): Boolean {
        if (!UpdateNotifier.hasPermission(ctx)) return false
        return try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            createChannel(nm)
            val openPi = PendingIntent.getActivity(
                ctx, REQ_OPEN,
                Intent(ctx, MedicineCalendarActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                piFlags()
            )
            val doses = timesPerDay(ctx)
            val doseLabel = if (doseIndex >= 0 && doses > 1) "（第 ${doseIndex + 1}/$doses 次）" else ""
            val title = (if (late) "该吃药啦（补发提醒）" else "该吃药啦") + doseLabel
            val text = if (late) {
                "刚才没按时弹出来，现在补上啦；点「已吃药」记一下今天"
            } else {
                "每天 $doses 次小提醒（${doseScheduleText(ctx)}）；点「已吃药」记一下今天"
            }
            // 全屏意图：息屏 / 锁屏时把吃药页直接弹到眼前（闹钟类通知才有的待遇）。
            // 普通通知在国产 ROM 上很容易被收进「无声通知」，这个能真正把人叫到。
            val fullPi = PendingIntent.getActivity(
                ctx, REQ_FULL,
                Intent(ctx, MedicineCalendarActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    ),
                piFlags()
            )
            val n = Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openPi)
                .setFullScreenIntent(fullPi, true)
                .addAction(R.drawable.ic_stat, "已吃药", takenPi(ctx))
                .setCategory(Notification.CATEGORY_ALARM)
                // 与系统闹钟一致：常驻通知，直到点「已吃药」才消失；退出 / 关闭软件也一直在
                .setOngoing(true)
                .setPriority(Notification.PRIORITY_MAX)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setDefaults(Notification.DEFAULT_SOUND or Notification.DEFAULT_VIBRATE)
                .build()
            nm.notify(NOTIF_ID, n)
            setAlarmShowing(ctx, true)
            true
        } catch (e: Throwable) {
            android.util.Log.w("MedicineReminder", "notifyNow: ${e.message}")
            false
        }
    }

    fun cancelNotification(ctx: Context) {
        setAlarmShowing(ctx, false)
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(NOTIF_ID)
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /** 取消「每日吃药提醒 · 已开启」常驻状态通知（与闹钟通知 id 不同，互不干扰）。 */
    fun cancelStatusNotification(ctx: Context) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(STATUS_NOTIF_ID)
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /** v1.0.0.118：收掉「今日未吃药」常驻提醒，并清掉展示日期。 */
    fun cancelResidentNotification(ctx: Context) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(RESIDENT_NOTIF_ID)
        } catch (e: Throwable) {
            // 忽略
        }
        try {
            prefs(ctx).edit().remove(KEY_RESIDENT_DATE).apply()
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /**
     * v1.0.0.118：今日未吃药 → 挂一条划不掉的常驻提醒；已吃药 / 开关关了 / 零点抑制窗口内 → 收掉。
     * v1.0.0.121：还要过了今天第一剂吃药时间才挂——没到吃药点就不打扰，到点才挂出常驻条。
     * 点击通知只进吃药日历，**不自动消失**；只有日历里点「今天已吃药」才由 setTaken() 收掉。
     */
    private fun syncResidentNotification(ctx: Context) {
        val now = System.currentTimeMillis()
        val suppressedAt = try {
            prefs(ctx).getLong(KEY_RESIDENT_SUPPRESSED_AT, 0L)
        } catch (e: Throwable) {
            0L
        }
        val inMidnightWindow = suppressedAt > 0L && now - suppressedAt in 0..MIDNIGHT_SUPPRESS_MS
        // v1.0.0.121：第一剂吃药时间之前（00:00 到首个吃药点之间）不挂常驻提醒
        val beforeDoseTime = now < firstDoseMillisToday(ctx)
        if (!isResidentOn(ctx) || isTaken(ctx) || inMidnightWindow || beforeDoseTime) {
            cancelResidentNotification(ctx)
            return
        }
        val shownDate = try {
            prefs(ctx).getString(KEY_RESIDENT_DATE, "") ?: ""
        } catch (e: Throwable) {
            ""
        }
        if (shownDate != todayKey()) {
            // 昨天留下的旧条先撤掉，再用今天的日期重贴，绝不跨天残留
            try {
                (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .cancel(RESIDENT_NOTIF_ID)
            } catch (e: Throwable) {
                // 忽略
            }
            try {
                prefs(ctx).edit().putString(KEY_RESIDENT_DATE, todayKey()).apply()
            } catch (e: Throwable) {
                // 忽略
            }
        }
        postResidentNotification(ctx)
    }

    /** 常驻提醒本体：ongoing（左右滑 / 删除无效），点进去吃药日历，不自动消失、不响铃。 */
    private fun postResidentNotification(ctx: Context) {
        if (!UpdateNotifier.hasPermission(ctx)) return
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            createResidentChannel(nm)
            val openPi = PendingIntent.getActivity(
                ctx, REQ_OPEN,
                Intent(ctx, MedicineCalendarActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                piFlags()
            )
            val n = Notification.Builder(ctx, RESIDENT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("该吃药啦 · 今日还没吃药")
                .setContentText("点开通知进吃药日历，点「今天已吃药」后消失；划不掉，零点自动收起")
                .setContentIntent(openPi)
                .setCategory(Notification.CATEGORY_REMINDER)
                // 常驻：左右滑 / 通知栏「清空」都拿它没办法，只能走「今天已吃药」或零点
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setPriority(Notification.PRIORITY_DEFAULT)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .build()
            nm.notify(RESIDENT_NOTIF_ID, n)
        } catch (e: Throwable) {
            android.util.Log.w("MedicineReminder", "postResidentNotification: ${e.message}")
        }
    }

    /** 常驻渠道：静默、不震动、锁屏可见，只负责一直挂着。 */
    private fun createResidentChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            if (nm.getNotificationChannel(RESIDENT_CHANNEL_ID) != null) return
        } catch (e: Throwable) {
            return
        }
        val ch = NotificationChannel(
            RESIDENT_CHANNEL_ID, "吃药未服常驻提醒", NotificationManager.IMPORTANCE_DEFAULT
        )
        ch.description = "今日未吃药时一直显示；划不掉，点今天已吃药后消失，零点自动收起"
        ch.enableVibration(false)
        ch.setShowBadge(false)
        try {
            ch.setSound(null, null)
        } catch (e: Throwable) {
            // 忽略
        }
        ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        try {
            nm.createNotificationChannel(ch)
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /** 状态通知被用户划掉时回调：把「吃药常驻通知」开关关掉，杜绝自愈路径反复贴回。 */
    private fun statusDismissPi(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, REQ_STATUS_DISMISS,
            Intent(ctx, MedicineAlarmReceiver::class.java).setAction(ACTION_STATUS_DISMISSED),
            piFlags()
        )

    /**
     * 状态通知：用户主动开启「吃药常驻通知」时显示「每日吃药提醒 · 已开启」+ 下次提醒时间；
     * 关闭或手动划掉时由 [syncMedicineNotification] 取消。不响铃、不震动、不弹全屏。
     */
    fun postStatusNotification(ctx: Context) {
        if (!UpdateNotifier.hasPermission(ctx)) return
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            createStatusChannel(nm)
            val openPi = PendingIntent.getActivity(
                ctx, REQ_OPEN,
                Intent(ctx, MedicineCalendarActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                piFlags()
            )
            val taken = isTaken(ctx)
            val title = "每日吃药提醒 · 已开启"
            val text = if (taken) {
                "今天吃过啦 ✓ · 下次提醒 ${nextTriggerText(ctx)}"
            } else {
                "下次提醒 ${nextTriggerText(ctx)}（点开能看吃药日历）"
            }
            val n = Notification.Builder(ctx, STATUS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openPi)
                .setDeleteIntent(statusDismissPi(ctx))
                .setCategory(Notification.CATEGORY_STATUS)
                // 不再 setOngoing(true)：这条状态条必须能由用户手动划掉；
                // 划掉时 deleteIntent 会把开关关掉，彻底不再自动贴回来。
                .setOngoing(false)
                .setPriority(Notification.PRIORITY_DEFAULT)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .build()
            nm.notify(STATUS_NOTIF_ID, n)
        } catch (e: Throwable) {
            android.util.Log.w("MedicineReminder", "postStatusNotification: ${e.message}")
        }
    }

    /** 状态渠道：不响铃、不震动，仅常驻显示状态（避免每次刷新都响铃）。 */
    private fun createStatusChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            if (nm.getNotificationChannel(STATUS_CHANNEL_ID) != null) return
        } catch (e: Throwable) {
            return
        }
        val ch = NotificationChannel(
            STATUS_CHANNEL_ID, "吃药提醒状态", NotificationManager.IMPORTANCE_DEFAULT
        )
        ch.description = "吃药提醒开启时的常驻状态提示（不响铃）"
        ch.enableVibration(false)
        try {
            ch.setSound(null, null)
        } catch (e: Throwable) {
            // 忽略
        }
        ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        try {
            nm.createNotificationChannel(ch)
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /**
     * 根据开关与今天吃药状态同步通知（v1.0.0.118）：
     * - 提醒总开关关闭 → 到点闹钟通知、旧状态条、常驻提醒、零点闹钟全部收掉；
     * - 提醒开着 + 今天没吃药 + 常驻开关开着 → 挂「今日还没吃药」常驻提醒：
     *   左右滑 / 删除无效，点进去吃药日历，点「今天已吃药」才消失，零点自动收起；
     * - 今天已吃 → 常驻提醒收掉。
     * 到点的「该吃药了」闹钟通知仍由 notifyNow() 用独立 id 弹出，互不顶替。
     */
    fun syncMedicineNotification(ctx: Context) {
        // v198 兜底：今天已吃药 / 用户手动关过守护通知时，任何一条自愈路径
        // （守护服务、亮屏、解锁、充电、改时间、每 30 分钟精确守护…）都不许把守护条贴回来。
        if (!shouldShowGuard(ctx)) MedicineGuardService.stopQuiet(ctx)
        // 昨天的闹钟通知已过期：清掉标记，让下方按今天的状态重新刷新
        val ad = alarmShowingDate(ctx)
        if (ad.isNotEmpty() && ad != todayKey()) setAlarmShowing(ctx, false)
        if (!isEnabled(ctx)) {
            cancelNotification(ctx)
            cancelStatusNotification(ctx)
            cancelResidentNotification(ctx)
            return
        }
        // v118：旧的可划掉状态条彻底停用，避免和新常驻提醒两条并存
        cancelStatusNotification(ctx)
        syncResidentNotification(ctx)
    }

    private fun createChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        for (oldId in OLD_CHANNEL_IDS) {
            try {
                if (nm.getNotificationChannel(oldId) != null) {
                    nm.deleteNotificationChannel(oldId)
                }
            } catch (e: Throwable) {
                // 部分 ROM 不允许删除渠道，忽略即可
            }
        }
        val exist = try {
            nm.getNotificationChannel(CHANNEL_ID)
        } catch (e: Throwable) {
            null
        }
        if (exist != null) {
            if (exist.importance == NotificationManager.IMPORTANCE_NONE) {
                try {
                    nm.deleteNotificationChannel(CHANNEL_ID)
                } catch (e: Throwable) {
                    return
                }
            } else {
                return
            }
        }
        val ch = NotificationChannel(
            CHANNEL_ID, "吃药提醒", NotificationManager.IMPORTANCE_MAX
        )
        ch.description = "每天到点提醒吃药，可点通知上的「已吃药」记录"
        ch.enableVibration(true)
        ch.setShowBadge(true)
        ch.setBypassDnd(true)
        ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        try {
            ch.setSound(
                Settings.System.DEFAULT_NOTIFICATION_URI,
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .build()
            )
        } catch (e: Throwable) {
            // 拿不到默认铃声就交给系统默认行为
        }
        nm.createNotificationChannel(ch)
    }

    // ---------------- 自检（「关于」页用） ----------------

    /** 下次提醒时间，形如「09-19 09:00」。 */
    fun nextTriggerText(ctx: Context): String {
        val f = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        return f.format(Date(nextTriggerMillis(ctx)))
    }

    /** Android 12+ 起精确闹钟是「特殊权限」，被关掉时精确路会失效（我们还有后两路）。 */
    fun canScheduleExact(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        } catch (e: Throwable) {
            false
        }
    }

    /** 跳到系统的「闹钟与提醒」授权页（Android 12+ 才有）。 */
    fun openExactAlarmSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(android.net.Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Throwable) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(android.net.Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e2: Throwable) {
                // 忽略
            }
        }
    }

    /** 上次成功挂载闹钟的时间描述（自检用）。 */
    fun lastScheduleText(ctx: Context): String {
        val t = prefs(ctx).getLong(KEY_LAST_SCHEDULE, 0L)
        if (t <= 0L) return "未挂载"
        val min = Math.max(0L, (System.currentTimeMillis() - t) / 60000L)
        return when {
            min < 1 -> "刚刚"
            min < 60 -> "${min} 分钟前"
            min < 60 * 24 -> "${min / 60} 小时前"
            else -> "${min / 1440} 天前"
        }
    }

    /** 上次真正发出提醒通知的时刻描述（自检用：「没发过」说明确实没发出来）。 */
    fun lastNotifyText(ctx: Context): String {
        val t = prefs(ctx).getLong(KEY_LAST_NOTIFY_TIME, 0L)
        if (t <= 0L) return "还没发过呢"
        return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(t))
    }

    /** 「关于」页状态行：一眼看出提醒到底挂上没有、卡在哪一环。 */
    fun statusText(ctx: Context): String {
        val on = isEnabled(ctx)
        if (!on) return "提醒关啦 · 已记录 ${takenCount(ctx)} 天"
        val takenNow = isTaken(ctx)
        val today = if (takenNow) "吃过啦 ✓" else "还没吃"
        // v1.0.0.65：吃药记录补上「已吃药」的具体时刻，精确到秒；v204 补记的标志也跟着标出来
        val at = if (takenNow) takenTimeText(ctx) else ""
        val makeupTail = if (takenNow && isMakeup(ctx)) "（补记）" else ""
        val takenLine = if (at.isNotEmpty()) "\n已吃药时间：$at$makeupTail"
            else if (takenNow) "\n已吃药时间：旧记录只记到日期$makeupTail" else ""
        val n = timesPerDay(ctx)
        val sched = if (n > 1) "\n每天 $n 次哦：${doseScheduleText(ctx)}" else ""
        val tail = if (nextIsCustom(ctx)) "（手动改过啦）" else ""
        return "今天：$today · 已记录 ${takenCount(ctx)} 天$takenLine\n下次提醒 ${nextTriggerText(ctx)}$tail$sched"
    }
}
