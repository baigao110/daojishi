package com.baigao.countdown

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Collections
import java.util.Locale

/**
 * 「找回小内置」里的一条可恢复项。
 * v1.0.0.123（versionCode 262）：id 非空 = 按删除时存下的逐条快照（backup_{类型}_{id}）原样插回列表，
 * 这样新建的内置倒计时和出厂默认那条共用同一档位时也能各自找回；id 为空 = 老版本无逐条快照，
 * 仍按档位清标记 + 补齐。
 */
private data class RestorableBuiltIn(
    val type: Int,
    val id: String,
    val title: String,
    val subtitle: String
)

class MainActivity : Activity() {

    private lateinit var scrollView: ScrollView
    private lateinit var listContainer: LinearLayout
    private lateinit var dragLayer: FrameLayout
    /** v1.0.0.123（versionCode 264）：按名称即时查找倒计时。 */
    private lateinit var searchEt: EditText
    private lateinit var searchClearBtn: View
    private var data = mutableListOf<Countdown>()
    /** 待弹「完成使命」提示框的华都云境悦府 N 日倒计时标题清单（收割后暂存，弹完清空）。 */
    private var pendingMissionTitles = mutableListOf<String>()
    private var overlayDialog: AlertDialog? = null
    private var dragInfo: DragInfo? = null

    /** v156：卡片上「显示模式 / 动画 / 颜色」三颗按钮弹出的下拉面板（同一时刻只开一层）。 */
    private var pickPopup: PopupWindow? = null
    /** v1.0.0.123（versionCode 270）：下拉框开着时挂起的列表重建，等它收起再执行。 */
    private var rebuildPending = false

    /**
     * v1.0.0.103：进度状态按计时器 id 存在 Activity，不再只挂在行对象上。
     * rebuildList() 会 removeAllViews 并新建全部 CountdownRow，旧引用变成孤儿 View：
     * 之前所有进度回调都写给那个孤儿，界面上就是「更新到一半进度突然没了」。
     */
    private var updatingRowId = ""
    private var updatingStatusText = ""
    private var updatingDone = 0L
    private var updatingTotal = 0L
    private var updatingIndex = 0
    private var updatingCount = 0
    /** 每次都按 id 重新从当前列表里找行，重建后依然刷得到。 */
    private val updatingRow: CountdownRow?
        get() {
            if (updatingRowId.isBlank()) return null
            for (i in 0 until listContainer.childCount) {
                val r = listContainer.getChildAt(i) as? CountdownRow ?: continue
                if (r.boundId == updatingRowId) return r
            }
            return null
        }

    /** 已被用户删除的内置倒计时类型（存 SharedPreferences，避免下次启动又被自动补齐）。 */
    private lateinit var removedPrefs: SharedPreferences
    private val removedBuiltIns = mutableSetOf<Int>()

    /**
     * v1.0.0.123（versionCode 262）：被删掉的内置倒计时「逐条」记号（"类型:id"）。
     * 新建内置倒计时与出厂默认项共用同一档位（默认每小时），旧版只按档位记删除、
     * 找回时又被「同档已有一条在列表里」挡住；逐条记下 id 后，每条删掉时各存一份
     * 「backup_{类型}_{id}」快照，找回时按 id 直接插回，主界面列表立刻能看到。
     */
    private val removedEntryKeys = mutableSetOf<String>()

    private fun removedEntryKey(type: Int, id: String): String = "$type:$id"

    private fun saveRemovedEntryKeys() {
        removedPrefs.edit()
            .putStringSet("removed_entry_keys", removedEntryKeys.toSet())
            .apply()
    }

    /** 清掉某些已下线档位对应的逐条删除记号（与备份快照一起扫干净）。 */
    private fun dropRemovedEntryKeys(types: Collection<Int>) {
        if (types.isEmpty()) return
        val prefixes = types.map { "$it:" }
        if (removedEntryKeys.removeAll { k -> prefixes.any { k.startsWith(it) } }) {
            saveRemovedEntryKeys()
        }
    }

    /**
     * 出厂内置档位的「已登记」快照（builtin_factory / seen_types）。
     * 每新增一档内置倒计时，第一次启动就把它强制补回来（清掉可能残留的删除 /
     * 完成使命标记），之后不再干预 —— 用户手动删掉的内置项照旧不自动复活。
     * 于是「新增内置倒计时」随 APK 出厂：重装 / 新装 / 升级后一定在列表里。
     */
    private lateinit var factoryPrefs: SharedPreferences
    private val seenFactoryTypes = mutableSetOf<Int>()

    /** 内置倒计时的「自定义排序」快照（用户长按拖过之后记住；没拖过就是空，走默认顺序）。 */
    private lateinit var orderPrefs: SharedPreferences

    /**
     * 内置倒计时的出厂顺序（越靠前走得越少）：每分钟 → 每5分钟、每10分钟、每半小时、
     * 每小时、当日 → 每周 → 当月 → 11/22零点 → 11/22下午1点半 → 双12 → 今年 →
     * 元旦 → 除夕 → 春节初一 → 2027 二十四节气 24 档（小寒打头）。
     * ⚠️ v1.0.0.123（versionCode 267）：2026 那 24 档整体下线不可找回
     * （见 purgeLegacyJieqi2026）—— 它们在 2026 年过后滚进 2027，与 2027 档完全重复。
     * ⚠️ v1.0.0.65：GTA6 与双11 两档整体下线、不可找回（见 purgeRetiredBuiltIns）。
     * ⚠️ v154 把 v151 那批（每2~9分钟、每2~23 小时，共 29 个档）整个下线了：出厂顺序与
     *    「倒计时类型」里都摘掉，老数据里的那几十条由 dropRetiredSteps() 启动即清。
     *    数量与顺序都不写死在文案里（见下面几处文案），免得再添一档时又漏改一处。
     *    内置类型常量 13~41 照旧留着不回收（见 BuiltIn），万一哪天再挂回来老数据认得出来。
     * 这份常量永远不动：用户拖出来的自定义顺序另存一份（见 orderPrefs），
     * 所以「自定义排序」怎么拖都不会污染默认顺序 —— 想回到出厂顺序，
     * 在「找回小内置」里点「主界面默认排序」即可。
     */
    private val defaultBuiltInOrder: List<Int> =
        // v1.0.0.70（210）：常规档照旧在前，「今年倒计时」之后依次是除夕、春节初一，
        // 再接 2027 二十四节气 24 档（小寒打头）；新档由 ensureFreshBuiltIns 强制补回。
        listOf(
            BuiltIn.MINUTE,
            BuiltIn.FIVE_MIN,
            BuiltIn.TEN_MIN, BuiltIn.HALF_HOUR, BuiltIn.HOUR,
            BuiltIn.DAY, BuiltIn.WEEK,
            BuiltIn.WEDNESDAY_20,  // v1.0.0.108：每周三晚上8点，紧跟「每周倒计时」、在「当月倒计时」前
            BuiltIn.MONTH,
            BuiltIn.NOV22, BuiltIn.NOV22_1330,  // v199：当月之后；v1.0.0.65 起 GTA6 / 双11 已下线
            BuiltIn.DOUBLE_12,
            BuiltIn.YEAR,  // v165：今年倒计时
            BuiltIn.NEW_YEAR_DAY,  // v265：元旦（紧跟今年、除夕之前），与除夕同款滚动跳年
            BuiltIn.CHUXI, BuiltIn.SPRING_FESTIVAL  // v210 / v267：紧跟今年，排在小寒等 24 档节气前面
        ) + (BuiltIn.JIEQI_2027_FIRST..BuiltIn.JIEQI_2027_LAST).toList()

    /**
     * 内置项的名字 / 默认备注，按类型索引（顺序单独由 defaultBuiltInOrder 管）。
     * 名字一律取 BuiltIn.factoryTitle()（跳年档带当前目标年份，如「2027年元旦倒计时」；
     * 其余档等同 BuiltIn.nameOf()）—— 卡片、下拉框、恢复内置对话框三处不会各写一份编错。
     */
    private val builtInInfo = (listOf(
        BuiltIn.MINUTE to "距离本分钟结束",
        BuiltIn.FIVE_MIN to "距离本5分钟结束",
        BuiltIn.TEN_MIN to "距离本10分钟结束",
        BuiltIn.HALF_HOUR to "距离本半小时结束",
        BuiltIn.HOUR to "距离本小时结束",
        BuiltIn.DAY to "距离今日结束",
        BuiltIn.WEEK to "距离本周结束",
        BuiltIn.WEDNESDAY_20 to "距离本周三晚上8点结束",
        BuiltIn.MONTH to "距离本月结束",
        BuiltIn.NOV22 to "距离2026年11月22日0点整",
        BuiltIn.NOV22_1330 to "距离2026年11月22日13点30分",
        BuiltIn.DOUBLE_12 to "距离双12（12月12日 0点整）",
        BuiltIn.YEAR to "距离今年结束",
        BuiltIn.NEW_YEAR_DAY to "距离元旦（公历1月1日）",
    ) + (BuiltIn.JIEQI_2027_FIRST..BuiltIn.JIEQI_2027_LAST).map { t ->
        t to "距离${BuiltIn.jieqiText(t)}"
    } + listOf(
        BuiltIn.CHUXI to "距离除夕（农历腊月最后一天）",
        BuiltIn.SPRING_FESTIVAL to "距离春节初一（农历正月初一）"
    )
    ).associate { it.first to Pair(BuiltIn.factoryTitle(it.first), it.second) }

    // 多选删除
    private var multiSelectOn = false
    private val selectedIds = mutableSetOf<String>()
    private lateinit var selBar: View
    /** v1.0.0.123（versionCode 274）：主界面「主界面默认排序」按钮，拖过内置排序才露出。 */
    private lateinit var defaultOrderBtn: View
    private lateinit var selCountTv: TextView

    // 扇形菜单相关
    private lateinit var addBtn: Button
    private lateinit var menuBackdrop: View
    private lateinit var menuItemAdd: View
    private lateinit var menuItemAbout: View
    private lateinit var menuItemRestore: View
    private lateinit var menuItemMedicine: View
    /** v1.0.0.79：加号扇形菜单里的「计时器」入口。 */
    private lateinit var menuItemTimer: View
    private var menuOpen = false

    /** 主界面每秒刷新一次，让列表里的倒计时数字实时跳动（风格与悬浮窗一致）。 */
    private val tickHandler = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            try {
                // 归零的华都云境悦府12~20日倒计时：自动删除并弹提示（幂等，重复调用安全）
                reapCompletedMissions()
                // 内置倒计时（当日 / 当月 / 每年滚动档）跨天、跨月、跨年后目标时间会变；
                // 拖动排序过程中不重建，避免打断操作。
                if (refreshBuiltInTargets() && dragInfo == null) {
                    // v1.0.0.108：节气跨过交节点后目标跳到下一年，按新目标重排节气段
                    // （最近的节气排到「今年倒计时」后面，跨过去的那个挪到 24 档末尾）。
                    // v1.0.0.123（versionCode 270）：只有内置项的顺序真的变化时才重建列表；
                    // 单纯跨分钟 / 跨小时滚动目标或补年份不需要重建，行对象本来就是 data 里的同一实例。
                    val orderBefore = data.map { it.id }
                    applyBuiltInOrder()
                    CountdownStore.save(this@MainActivity, data)
                    if (data.map { it.id } != orderBefore) rebuildList()
                    syncService()
                }
                // v1.0.0.123（versionCode 271）：走秒刷新绝不能放进 else 分支！
                // 内置目标滚动 / 标题补年份都会让 refreshBuiltInTargets() 返回 true；
                // 一旦某档持续返回 true，else 里的 refreshTime 就永远不执行，主界面全部冻住不走秒
                //（悬浮窗靠服务自己的时钟照常跳）。所以无论目标是否变化，每帧都统一按 now 刷一遍。
                // 一帧内共用一个 now，保证所有倒计时的秒数同时跳变（原先各行各自取时间，
                // 跨秒边界时彼此差 1 秒，看起来像不同步）
                val now = AlignedClock.now()
                // v163：循环开着的那几条归零后自动重新起一轮（目标时间 / 已响铃都回位）：
                // 存盘并把新目标同步给悬浮窗，列表和悬浮窗两边看到的都是重新起跑的那条
                var loopRestarted = false
                for (c in data) {
                    if (c.advanceLoop(now)) loopRestarted = true
                }
                if (loopRestarted) {
                    CountdownStore.save(this@MainActivity, data)
                    syncService()
                }
                for (i in 0 until listContainer.childCount) {
                    (listContainer.getChildAt(i) as? CountdownRow)?.run {
                        refreshTime(now)
                        // 内置项备注（如「距离17点整结束」）也要跟着整点/日期同步刷新
                        refreshRemark()
                    }
                }
                // 拖动中的浮层不在 listContainer 里，单独刷新，保证手上的卡片也在走秒
                dragInfo?.ghost?.refreshTimeQuiet(now)
            } catch (t: Throwable) {
                android.util.Log.w("MainActivity", "tick: ${t.message}")
            } finally {
                // 对齐到整秒：每次刷新都落在整秒之后 15ms，所有条目同一瞬间跳秒，
                // 也不会像固定 1000ms 定时那样累积漂移（漂移会造成停顿、跳 2 秒）。
                // 放进 finally：即使某一帧异常也不许永久停表。
                tickHandler.postDelayed(this, millisToNextSecond())
                startMsTick()
            }
        }
    }

    /**
     * v172：毫秒模式专用高频副时钟。
     * 主时钟每秒对齐整秒刷新，毫秒模式只能显示「秒×1000」的假毫秒；
     * 这里以 ~30fps 只刷「正处在毫秒模式」的卡片，且只改时间文本（不播跳秒动画，避免 30fps 动画糊成一团）。
     * 没有毫秒模式卡片时它自然停摆，不空转。
     */
    private val msTickHandler = Handler(Looper.getMainLooper())
    private val msTickRunnable = object : Runnable {
        override fun run() {
            val live = System.currentTimeMillis()
            for (i in 0 until listContainer.childCount) {
                (listContainer.getChildAt(i) as? CountdownRow)?.let { row ->
                    if (row.isMillisNow()) row.refreshTimeFast(live)
                }
            }
            dragInfo?.ghost?.let { ghost ->
                if (ghost.isMillisNow()) ghost.refreshTimeFast(live)
            }
            if (hasMillisModeItem()) msTickHandler.postDelayed(this, 33L)
        }
    }
    private fun hasMillisModeItem(): Boolean =
        data.any { CountdownFormatter.isMillisMode(it.displayMode, it.builtIn) }
    /** 启动/续命毫秒副时钟（幂等：先撤再排，避免重复排期）。 */
    private fun startMsTick() {
        msTickHandler.removeCallbacks(msTickRunnable)
        if (hasMillisModeItem()) msTickHandler.post(msTickRunnable)
    }
    private fun stopMsTick() {
        msTickHandler.removeCallbacks(msTickRunnable)
    }

    /** 接收服务的"数据已变化"广播（如悬浮窗内隐藏/显示），实时刷新列表。 */
    private val dataChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            loadData()
            rebuildList()
        }
    }

    /** 读取本地数据，并确保出厂顺序里那些内置项（每分钟 … 当月 / 11/22 两档 / 双12 / 今年）始终存在。 */
    private fun loadData() {
        data = CountdownStore.load(this)
        // 新增的内置倒计时随 APK 出厂：全新安装清空历史删除标记；升级 / 重装时把
        // 「出厂清单里本机还没登记过」的新档位强制补齐一次，绝不被老标记挡住。
        ensureFreshBuiltIns()
        // ⚠️ v159：「100年内倒计时」整个档位删干净了，老数据里躺着的那几条连同它们的
        // 备份快照一起清掉（列表里不该再留着已经选不中的那一档）
        dropRetiredCentury()
        // ⚠️ v154：v151 那批 29 个周期滚动档整体下线，老数据里的条目与快照一并清掉
        dropRetiredSteps()
        // v1.0.0.63：华都云境悦府整套倒计时整体删除、不可找回（见 purgeHuaduAll）
        purgeHuaduAll()
        // v1.0.0.65：GTA6 / 双11 两档整体删除、不可找回（见 purgeRetiredBuiltIns）
        purgeRetiredBuiltIns()
        // v1.0.0.123（versionCode 267）：2026 那 24 档节气滚进 2027 后与 2027 档完全重复，整体下线
        purgeLegacyJieqi2026()
        if (ensureBuiltInTimers()) CountdownStore.save(this, data)
        // 内置倒计时的顺序：拖过就按拖出来的顺序，没拖过就按出厂顺序（见 defaultBuiltInOrder）
        applyBuiltInOrder()
        // 归零的华都云境悦府12~20日倒计时：自动删除并弹「已完成使命」提示（华都已整体删除，此处对残留项兜底）
        reapCompletedMissions()
        // v203：双12 归零删除后，连「已删除」标记 / 设置快照一起清掉，彻底不可找回
        purgeRetiredDouble12()
        // v199：把「11月22日零点倒计时」的每 X 提醒一次对齐到当前开关 / 条目状态
        PickupReminder.sync(this)
    }

    /**
     * v159：「100年内倒计时」整个档位连同它的代码一起删了（见 BuiltIn 那个空号常量）——
     * 列表里原先躺着的那几条（用户以前挑日子生成的）也一并删掉，顺手把删掉时存的
     * 备份快照「backup_12_*」连同老 key「backup_12」清干净，免得「复」字框里还挂着
     * 一个再也选不中的类型。
     */
    private fun dropRetiredCentury() {
        val stale = data.filter { it.builtIn == BuiltIn.CENTURY }
        val wiped = stale.isNotEmpty() || removedBuiltIns.remove(BuiltIn.CENTURY)
        if (wiped) {
            removedPrefs.edit()
                .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
                .apply()
            dropRemovedEntryKeys(listOf(BuiltIn.CENTURY))
            for (key in removedPrefs.all.keys) {
                if (key.startsWith("backup_${BuiltIn.CENTURY}_") || key == "backup_${BuiltIn.CENTURY}") {
                    removedPrefs.edit().remove(key).apply()
                }
            }
        }
        if (stale.isNotEmpty()) {
            val staleIds = stale.map { it.id }.toHashSet()
            data.removeAll { c -> c.id in staleIds }
            CountdownStore.save(this, data)
            rebuildList()
            syncService()
        }
    }

    /**
     * v154：v151 那批「每 2~9 分钟 / 每 2~23 小时」一共 29 个档整体下线（见
     * defaultBuiltInOrder 与「倒计时类型」下拉框都已经把它们摘掉了），所以启动后要把老
     * 数据里躺着的那几十条连同各自的备份快照一起清干净 —— 列表里本来就不该再留着
     * 已经选不中的那一批。内置类型常量 13~41 照旧留着不回收（见 BuiltIn），
     * 万一哪天再挂回来，老数据认得出来。
     */
    private fun dropRetiredSteps() {
        val stale = data.filter { it.builtIn in BuiltIn.MIN_2..BuiltIn.HOUR_23 }
        if (stale.isEmpty()) {
            // 一条都没剩下也扫一遍：快照和「已删除」标记挂在 SharedPreferences 里，
            // 不点一遍就会让「复」字框里多出一堆再也选不中的条目
            sweepRetiredStepKeys()
            return
        }
        val staleIds = stale.map { it.id }.toHashSet()  // ⚠️ Countdown.id 是 UUID 字符串，不是 Long
        data.removeAll { c -> c.id in staleIds }
        sweepRetiredStepKeys()
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /**
     * v1.0.0.63：华都云境悦府整套倒计时整体删除、不可找回。
     * 覆盖：主档（HUADU=3）、购房正计时（HUADU_BUY=43）、12~31 日各档（HUADU_12..HUADU_28=44..54），
     * 以及用户自建、标题以「华都云境悦府」开头的任何条目（名称兜底，防历史残留）。
     * 启动即清：从列表移除、清掉设置快照与「已删除 / 已完成使命」标记，重装或「恢复内置」都不会再生成。
     */
    private fun purgeHuaduAll() {
        val huaduTypes = setOf(
            BuiltIn.HUADU, BuiltIn.HUADU_BUY,
            BuiltIn.HUADU_12, BuiltIn.HUADU_13, BuiltIn.HUADU_14,
            BuiltIn.HUADU_15, BuiltIn.HUADU_16, BuiltIn.HUADU_17, BuiltIn.HUADU_18,
            BuiltIn.HUADU_19, BuiltIn.HUADU_20, BuiltIn.HUADU_21, BuiltIn.HUADU_28
        )
        val removed = data.filter {
            it.builtIn in huaduTypes || it.title.startsWith("华都云境悦府")
        }
        if (removed.isEmpty()) return
        val removedIds = removed.map { it.id }.toHashSet()
        data.removeAll { c -> c.id in removedIds }
        // 清掉被删华都项的设置快照与「已删除」标记，避免「恢复内置」里还挂着可找回项
        for (t in huaduTypes) {
            removedBuiltIns.remove(t)
            removedPrefs.edit().remove("backup_$t").apply()
            for (key in removedPrefs.all.keys) {
                if (key.startsWith("backup_${t}_")) removedPrefs.edit().remove(key).apply()
            }
        }
        removedPrefs.edit()
            .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
            .apply()
        dropRemovedEntryKeys(huaduTypes)
        // 清「已完成使命」标记里残留的华都类型（同一份 builtin_removed 偏好）
        val mdSet = removedPrefs.getStringSet("mission_done_types", emptySet())
            ?.toMutableSet() ?: mutableSetOf()
        if (mdSet.removeAll(huaduTypes.map { it.toString() })) {
            removedPrefs.edit().putStringSet("mission_done_types", mdSet).apply()
        }
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /**
     * v203：双12倒计时「归零后即可删除，不用找回」的兜底清理。
     * 双12 自本版起是固定目标 2026-12-12 00:00:00，到点由
     * CountdownStore.reapCompletedMissions() 收割并写 mission_done_types；
     * ensureBuiltIn() 与 missingBuiltIns() 都认这个标记，所以不会自动补齐、
     * 「＋ → 恢复内置」里也不会列出。这里再把历史上手动删除时留下的
     * 「已删除」标记与设置快照一并清掉，并清掉可能残留的条目，做到彻底不可找回。
     * 没到归零时刻时完全不动它 —— 出厂清单里仍保留双12，照常倒计时到 12/12 零点。
     */
    private fun purgeRetiredDouble12() {
        val due = (BuiltIn.fixedTargetMillis(BuiltIn.DOUBLE_12) ?: 0L) <= System.currentTimeMillis()
        val done = CountdownStore.isMissionDone(this, BuiltIn.DOUBLE_12)
        if (!due && !done) return
        // 全新安装会 clear 掉历史标记：归零后补回来，ensureBuiltIn()/missingBuiltIns() 才认，
        // 否则「＋ → 恢复内置」里又会冒出双12。
        if (!done) {
            val md = (removedPrefs.getStringSet("mission_done_types", emptySet())
                ?: emptySet()).toMutableSet()
            if (md.add(BuiltIn.DOUBLE_12.toString())) {
                removedPrefs.edit().putStringSet("mission_done_types", md).apply()
            }
        }
        var wiped = removedBuiltIns.remove(BuiltIn.DOUBLE_12)
        removedPrefs.edit().remove("backup_${BuiltIn.DOUBLE_12}").apply()
        for (key in removedPrefs.all.keys.toList()) {
            if (key.startsWith("backup_${BuiltIn.DOUBLE_12}_")) {
                removedPrefs.edit().remove(key).apply()
                wiped = true
            }
        }
        if (wiped) {
            removedPrefs.edit()
                .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
                .apply()
        }
        dropRemovedEntryKeys(listOf(BuiltIn.DOUBLE_12))
        val gone = data.filter { it.builtIn == BuiltIn.DOUBLE_12 }
        if (gone.isEmpty()) return
        val ids = gone.map { it.id }.toHashSet()
        data.removeAll { c -> c.id in ids }
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /**
     * v1.0.0.65：GTA6倒计时（builtIn=4）与双11倒计时（builtIn=55）整体删除、不可找回。
     * 启动即清：把列表里这两条移走，并清掉删除时留的设置快照与「已删除」标记；
     * 出厂清单（defaultBuiltInOrder）也已经摘掉，所以新装 / 升级 /「恢复内置」都不会再生成。
     * 编号常量保留不回收：老数据里万一还躺着这两档，认得出来才清得干净。
     */
    private fun purgeRetiredBuiltIns() {
        val retired = setOf(BuiltIn.GTA6, BuiltIn.DOUBLE_11)
        val gone = data.filter { it.builtIn in retired }
        // 列表里没有也要扫一遍标记与快照，免得「恢复内置」里还挂着可找回项
        var wiped = false
        for (t in retired) {
            if (removedBuiltIns.remove(t)) wiped = true
            removedPrefs.edit().remove("backup_$t").apply()
            for (key in removedPrefs.all.keys.toList()) {
                if (key.startsWith("backup_${t}_")) removedPrefs.edit().remove(key).apply()
            }
        }
        if (wiped) {
            removedPrefs.edit()
                .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
                .apply()
        }
        dropRemovedEntryKeys(retired)
        if (gone.isEmpty()) return
        val ids = gone.map { it.id }.toHashSet()
        data.removeAll { c -> c.id in ids }
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /**
     * v1.0.0.123（versionCode 267）：2026 那 24 档节气整体下线、不可找回。
     * 根因：48 档节气都用「此刻之后最近一次交节时刻」滚动，2026 年一过，2026 档的
     * 目标 / 标题 / 备注全部滚进 2027 年，与 2027 档完全重合，于是「2027年春分倒计时」
     * …「2027年冬至倒计时」各出现两条一模一样的条目。现在出厂清单只留 2027 这 24 档
     * （归零后照旧自动跳下一年、标题随目标年份变），启动即把老数据里 2026 那 24 档
     * 连同快照 / 删除标记 / 自定义排序清理干净，并同步悬浮窗。
     * 常量 59..82 保留不回收，老数据认得出来才能清得彻底。
     */
    private fun purgeLegacyJieqi2026() {
        val legacy = (BuiltIn.JIEQI_2026_FIRST..BuiltIn.JIEQI_2026_LAST).toSet()
        val gone = data.filter { it.builtIn in legacy }
        var wiped = false
        for (t in legacy) {
            if (removedBuiltIns.remove(t)) wiped = true
            removedPrefs.edit().remove("backup_$t").apply()
            for (key in removedPrefs.all.keys.toList()) {
                if (key.startsWith("backup_${t}_")) removedPrefs.edit().remove(key).apply()
            }
        }
        if (wiped) {
            removedPrefs.edit()
                .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
                .apply()
        }
        dropRemovedEntryKeys(legacy)
        val md = removedPrefs.getStringSet("mission_done_types", emptySet())
            ?.toMutableSet() ?: mutableSetOf()
        if (md.removeAll(legacy.map { it.toString() })) {
            removedPrefs.edit().putStringSet("mission_done_types", md).apply()
        }
        val custom = customBuiltInOrder().filter { it !in legacy }
        if (custom.size != customBuiltInOrder().size) {
            orderPrefs.edit().putString("builtin_order", custom.joinToString(",")).apply()
        }
        if (gone.isEmpty()) return
        val ids = gone.map { it.id }.toHashSet()
        data.removeAll { c -> c.id in ids }
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /** 清掉「每 2~9 分钟 / 每 2~23 小时」那 29 个类型（13~41）的备份快照与「已删除」标记。 */
    private fun sweepRetiredStepKeys() {
        var wiped = false
        for (key in removedPrefs.all.keys.toList()) {
            if (!key.startsWith("backup_")) continue
            val type = key.removePrefix("backup_").substringBefore("_").toIntOrNull() ?: continue
            if (type in BuiltIn.MIN_2..BuiltIn.HOUR_23) {
                removedPrefs.edit().remove(key).apply()
                wiped = true
            }
        }
        var marked = false
        for (t in BuiltIn.MIN_2..BuiltIn.HOUR_23) {
            if (removedBuiltIns.remove(t)) marked = true
        }
        dropRemovedEntryKeys((BuiltIn.MIN_2..BuiltIn.HOUR_23).toList())
        if (wiped || marked) {
            removedPrefs.edit()
                .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
                .apply()
        }
    }

    /**
     * 让「新增的内置倒计时」随 APK 出厂：重装 / 新装 / 升级后一定在列表里。
     *
     * 内置项本来每次启动都会由 ensureBuiltInTimers() 补齐，但两类历史标记会把它挡住：
     *   · removedBuiltIns（用户曾经删过这一档）
     *   · mission_done_types（老版本把某些档位归零后标成「完成使命」）
     * 新档位第一次在本机出现时，把这两类标记连同设置快照一起清掉，然后登记进
     * seen_types；后续启动不再干预，用户手动删除照旧生效、不会复活。
     * 全新安装（连数据文件都不存在）则直接清空所有历史标记，出厂清单整份补齐。
     */
    private fun ensureFreshBuiltIns() {
        val firstInstall = !CountdownStore.hasData(this)
        val fresh = defaultBuiltInOrder.filter { it !in seenFactoryTypes }
        if (firstInstall) {
            removedBuiltIns.clear()
            removedEntryKeys.clear()
            removedPrefs.edit().clear().apply()
        } else if (fresh.isNotEmpty()) {
            // 老版本第一次升级到带「出厂档位登记」的版本：只把当前出厂清单整份登记，
            // 不动用户以前删过的内置项（删了就不该复活）。之后再新增档位时，
            // fresh 里就只剩真正的新档，才会走下面的强制补齐。
            val targets: List<Int> = if (seenFactoryTypes.isEmpty()) emptyList() else fresh
            var wiped = false
            for (t in targets) {
                if (removedBuiltIns.remove(t)) wiped = true
                removedPrefs.edit().remove("backup_$t").apply()
                for (key in removedPrefs.all.keys.toList()) {
                    if (key.startsWith("backup_${t}_")) removedPrefs.edit().remove(key).apply()
                }
                val md = removedPrefs.getStringSet("mission_done_types", emptySet())
                    ?.toMutableSet() ?: mutableSetOf()
                if (md.remove(t.toString())) {
                    removedPrefs.edit().putStringSet("mission_done_types", md).apply()
                }
                dropRemovedEntryKeys(listOf(t))
            }
            if (wiped) {
                removedPrefs.edit()
                    .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
                    .apply()
            }
        }
        if (firstInstall || fresh.isNotEmpty()) {
            seenFactoryTypes.addAll(defaultBuiltInOrder)
            factoryPrefs.edit()
                .putStringSet("seen_types", seenFactoryTypes.map { it.toString() }.toSet())
                .apply()
        }
    }

    /** 补齐全部内置倒计时；返回是否新建（新建后才需要落盘）。 */
    private fun ensureBuiltInTimers(): Boolean {
        // 新补的内置项一律插到列表最前面，所以按出厂顺序「倒着」补：
        // 最后一个节气先插、第一个每分钟最后插，补完列表里内置项的顺序正好是
        // 出厂顺序（见 defaultBuiltInOrder）：每分钟 → 每5/10分钟 → 每半小时 → 每小时 → 当日 → 每周 → 当月 → 11/22零点 → 11/22下午1点半 → 双12 → 今年 → 元旦 → 除夕 → 春节初一 → 2027 二十四节气 24 档
        var added = false
        for (t in defaultBuiltInOrder.reversed()) {
            val info = builtInInfo[t] ?: continue
            if (ensureBuiltIn(t, info.first, info.second)) added = true
        }
        return added
    }

    /** 补齐单个内置倒计时；已存在则保留用户的位置、颜色、模式等配置。 */
    private fun ensureBuiltIn(type: Int, title: String, remark: String): Boolean {
        // 「完成使命」归零后自动删除的华都云境悦府 N 日倒计时：不再自动补齐
        if (CountdownStore.isMissionDone(this, type)) return false
        // 被用户删除过的内置项不再自动补齐，否则删完一重启又回来了
        if (type in removedBuiltIns) return false
        if (data.any { it.builtIn == type }) return false
        // 之前被删过：把删除时的设置整份还原（主题颜色、显示模式、跳秒动画、提示音、
        // 悬浮窗显隐 / 透明度 / 位置、备注等），只有目标时间由系统重新计算，
        // 于是恢复出来的内置项和删掉之前一模一样，只是重新开始计时。
        val backup = loadBuiltInBackup(type)
        val c = if (backup != null) {
            backup.builtIn = type
            if (backup.title.isBlank()) backup.title = title
            if (backup.remark.isBlank()) backup.remark = remark
            backup.finished = false      // 重新计时，允许再次响铃
            // 恢复出来的内置项沿用删除前的「手动目标时刻」标记：自己指定过时刻的照旧按那一刻倒数，没指定过的回到系统周期
            backup
        } else {
            Countdown(
                title = title,
                remark = remark,
                builtIn = type,
                // 当月 / GTA6 的「标准模式」就是「天时分秒模式」（与记录读取时的数据升级保持一致）
                displayMode = if (type in intArrayOf(BuiltIn.MONTH, BuiltIn.GTA6, BuiltIn.NOV22, BuiltIn.NOV22_1330, BuiltIn.DOUBLE_12)) {
                    CountdownFormatter.MODE_DAY_HMS
                } else 0,
                isVisible = false   // 默认不强制弹出悬浮窗，可在列表中点「显示」
            )
        }
        c.refreshBuiltInTarget()
        data.add(0, c)
        return true
    }

    /** 刷新所有内置倒计时的目标时间，返回是否有变化。 */
    private fun refreshBuiltInTargets(): Boolean {
        var changed = false
        for (c in data) {
            if (c.refreshBuiltInTarget()) {
                c.finished = false // 进入新的周期，允许再次响铃
                changed = true
            }
        }
        return changed
    }

    companion object {
        const val REQ_OVERLAY = 1001
        const val REQ_EDIT = 1003
        const val REQ_NOTIFY = 1004
        const val REQ_SOUND = 1005  // 卡片提示音按钮：只挑提示音、选完即存
        /** 通知点击：进主界面后弹出更新日志。 */
        const val EXTRA_SHOW_UPDATE = "show_update"
        /** 通知上的「立即更新」：进主界面后直接下载安装。 */
        const val EXTRA_UPDATE_NOW = "update_now"
        /** 悬浮窗服务收割到「完成使命」的倒计时后，拉起主界面弹提示框时携带的标题列表。 */
        const val EXTRA_MISSION_DONE = "mission_done"
        /** 进程存活期间只自动检查一次更新，避免每次 onResume 都弹窗。 */
        private var updateCheckedOnce = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UpdateManager.refreshCurrentVersion(applicationContext)
        setContentView(R.layout.activity_main)
        // v1.0.0.76：云端备份静默保活（每 7 天最多一次，失败无感）
        MedicineCloudSync.touch(this)

        removedPrefs = getSharedPreferences("builtin_removed", MODE_PRIVATE)
        removedBuiltIns.clear()
        removedEntryKeys.clear()
        removedPrefs.getStringSet("removed_entry_keys", emptySet())
            ?.forEach { removedEntryKeys.add(it) }
        factoryPrefs = getSharedPreferences("builtin_factory", MODE_PRIVATE)
        seenFactoryTypes.clear()
        factoryPrefs.getStringSet("seen_types", emptySet())?.forEach {
            it.toIntOrNull()?.let { t -> seenFactoryTypes.add(t) }
        }
        orderPrefs = getSharedPreferences("builtin_order", MODE_PRIVATE)

        // 多选删除那条横幅：选中几项、一起收起、退出多选
        selBar = findViewById(R.id.selectBar)
        selCountTv = findViewById(R.id.selCountTv)
        // v1.0.0.123（versionCode 274）：点它把全部倒计时恢复主界面默认排序，按钮随即自动消失
        defaultOrderBtn = findViewById(R.id.defaultOrderBtn)
        defaultOrderBtn.setOnClickListener { restoreDefaultOrder() }
        findViewById<View>(R.id.selOkBtn).setOnClickListener { deleteSelected() }
        findViewById<View>(R.id.selCancelBtn).setOnClickListener { exitMultiSelect() }
        findViewById<View>(R.id.selAllBtn).setOnClickListener { selectAllRows() }
        findViewById<View>(R.id.selNoneBtn).setOnClickListener { clearAllRows() }
        removedPrefs.getStringSet("types", emptySet())?.forEach { removedBuiltIns.add(it.toInt()) }

        scrollView = findViewById(R.id.scroll)
        listContainer = findViewById(R.id.listContainer)
        dragLayer = findViewById(R.id.dragLayer)
        // v1.0.0.123（versionCode 264）：输入名称里的任意字符，列表自动实时只显示匹配的倒计时
        searchEt = findViewById(R.id.searchEt)
        searchClearBtn = findViewById(R.id.searchClearBtn)
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                searchClearBtn.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                rebuildList()
            }
        })
        searchClearBtn.setOnClickListener {
            searchEt.setText("")
            searchEt.requestFocus()
        }

        // 扇形菜单：加号 -> 弹出“添加倒计时 / 计时器 / 吃药提醒 / 关于”；点空白收起
        addBtn = findViewById(R.id.addBtn)
        menuBackdrop = findViewById(R.id.menuBackdrop)
        menuItemAdd = findViewById(R.id.menuItemAdd)
        menuItemAbout = findViewById(R.id.menuItemAbout)
        menuItemRestore = findViewById(R.id.menuItemRestore)
        menuItemMedicine = findViewById(R.id.menuItemMedicine)
        menuItemTimer = findViewById(R.id.menuItemTimer)

        addBtn.setOnClickListener { toggleMenu() }
        menuBackdrop.setOnClickListener { closeMenu() }
        menuItemAdd.setOnClickListener {
            if (!menuOpen) return@setOnClickListener
            closeMenu()
            startActivityForResult(Intent(this, AddEditActivity::class.java), REQ_EDIT)
        }
        menuItemTimer.setOnClickListener {
            if (!menuOpen) return@setOnClickListener
            closeMenu()
            showTimerDialog()
        }
        menuItemAbout.setOnClickListener {
            if (!menuOpen) return@setOnClickListener
            closeMenu()
            startActivity(Intent(this, AboutActivity::class.java))
        }
        menuItemRestore.setOnClickListener {
            if (!menuOpen) return@setOnClickListener
            closeMenu()
            showRestoreBuiltInDialog()
        }

        menuItemMedicine.setOnClickListener {
            if (!menuOpen) return@setOnClickListener
            closeMenu()
            startActivity(Intent(this, MedicineReminderActivity::class.java))
        }

        // 挂上后台定期检查：App 不打开也能知道有新版本、收到通知。
        // 两条路并行 —— JobScheduler（系统统一调度、有网才跑，重启后自动恢复）
        // 与 AlarmManager（2 小时一次兜底），任一条跑通都会发通知。
        UpdateCheckJobService.schedule(this)
        UpdateCheckReceiver.schedule(this)
        // 每日吃药提醒：默认 09:00，开关与时间都在「吃药提醒」里改（点 + 号 → 吃药提醒）。
        // catchUp() = 三路冗余挂载 + 补发（今天该提醒的时刻已过却没响过，打开就立刻补一条）
        MedicineReminder.catchUp(this)
        // 启动即检查更新：发现新版本会强制弹出更新日志对话框，并发送一条系统通知
        handleUpdateIntent(intent)
        if (!updateCheckedOnce) {
            updateCheckedOnce = true
            // 首次申请通知权限时，权限弹窗还没走完，晚一点再检查，
            // 免得权限刚授权但通知判断仍按「未授权」跳过。
            val delay = if (ensureNotifyPermission()) 1500L else 0L
            window.decorView.postDelayed({
                if (!isFinishing) UpdateManager.check(this, forceDialog = true)
            }, delay)
        }
        // 首次安装或升级到新版本后，打开软件自动弹出一次免责声明（看过即记录，不再重复打扰）
        window.decorView.postDelayed({ DisclaimerManager.showOnLaunchIfNeeded(this) }, 300)
    }

    /**
     * Android 13+ 需要运行时授权才能发通知。
     * @return 是否刚刚发起了授权申请（此时更新检查应延后）。
     */
    private fun ensureNotifyPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        requestPermissions(
            arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY
        )
        return true
    }

    /**
     * 通知权限被拒后给一次明确引导：否则「收不到通知」会变成一个无解又无声的状态
     * （用户不知道自己拒过权限，应用也不知道该不该再弹）。
     */
    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_NOTIFY) return
        if (grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        showNotice(
            "需要先开个通知权限呀",
            "还没开通知权限呢，有新版本时就收不到系统通知啦。\n可以在系统设置里把本应用的通知权限打开哦。",
            "去设置看看"
        ) { UpdateNotifier.openSettings(this) }
    }

    /** 一行文字的提示对话框（风格与「关于」页一致）。 */
    private fun showNotice(title: String, message: String, positive: String, onOk: () -> Unit) {
        UpdateManager.showStyledDialog(this, title, positive, "先不了", true, onOk) { host ->
            val tv = TextView(this)
            tv.text = message
            tv.setTextColor(Color.WHITE)
            tv.textSize = 14f
            tv.setPadding(dp(4), dp(6), dp(4), dp(6))
            host.addView(tv)
        }
    }

    /** 处理从更新通知进来的意图：弹更新日志 / 直接下载安装。 */
    private fun handleUpdateIntent(i: Intent?) {
        val show = i?.getBooleanExtra(EXTRA_SHOW_UPDATE, false) ?: false
        val now = i?.getBooleanExtra(EXTRA_UPDATE_NOW, false) ?: false
        if (!show && !now) return
        i?.removeExtra(EXTRA_SHOW_UPDATE)
        i?.removeExtra(EXTRA_UPDATE_NOW)
        updateCheckedOnce = true
        // 用户是主动点通知进来的：无论如何都把更新提示页弹出来（不受拦截降级影响）
        UpdateManager.check(
            this, forceDialog = show, notify = false, forcePage = true
        ) { info ->
            if (info != null && now) UpdateManager.downloadAndInstall(this, info)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 悬浮窗服务收割到「完成使命」的倒计时后拉起本界面，这里接住标题清单去弹提示
        intent?.getStringArrayListExtra(EXTRA_MISSION_DONE)?.let { titles ->
            if (titles.isNotEmpty()) pendingMissionTitles.addAll(titles)
            intent.removeExtra(EXTRA_MISSION_DONE)
        }
        handleUpdateIntent(intent)
    }

    // ---------------- 扇形弹出菜单 ----------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun toggleMenu() {
        if (menuOpen) closeMenu() else openMenu()
    }

    private fun openMenu() {
        if (menuOpen) return
        menuOpen = true
        menuBackdrop.visibility = View.VISIBLE
        menuBackdrop.alpha = 0f
        menuBackdrop.animate().alpha(1f).setDuration(160).start()

        // 扇形菜单（speed-dial 风格）：五项都是 40dp 青色玻璃圆钮，锚定在右下角「+」按钮处。
        // v1.0.0.80：把半径从 115dp 放大到 160dp，相邻圆钮中心距约 56dp、净间隙约 16dp，
        // 手指点的时候不容易误触到隔壁那颗；仍沿同一条弧线按 20° 一张开，顺序不变。
        // 角度映射：About(15°) → Medicine(35°) → Timer(55°) → Add(75°) → Restore(95°，条件项)
        animateItemOut(menuItemAbout, -dp(41), -dp(155), 195)
        animateItemOut(menuItemMedicine, -dp(92), -dp(131), 130)
        animateItemOut(menuItemTimer, -dp(131), -dp(92), 65)
        animateItemOut(menuItemAdd, -dp(155), -dp(41), 0)
        // 「恢复内置」只在确实有内置倒计时不在列表里时才出现；
        // 全部都在列表时整项隐藏，点了加号也不会出现这一项。
        if (missingBuiltIns().isNotEmpty()) {
            animateItemOut(menuItemRestore, -dp(159), dp(14), 260)
        } else {
            menuItemRestore.visibility = View.GONE
            menuItemRestore.alpha = 0f
        }
        addBtn.animate().rotation(45f).setDuration(200).start()
    }

    private fun closeMenu() {
        if (!menuOpen) return
        menuOpen = false
        menuBackdrop.animate().alpha(0f).setDuration(160)
            .withEndAction { menuBackdrop.visibility = View.GONE }.start()
        animateItemIn(menuItemAdd, 0)
        animateItemIn(menuItemTimer, 65)
        animateItemIn(menuItemMedicine, 130)
        animateItemIn(menuItemAbout, 195)
        animateItemIn(menuItemRestore, 260)
        addBtn.animate().rotation(0f).setDuration(200).start()
    }

    private fun animateItemOut(v: View, dx: Int, dy: Int, delay: Long) {
        v.visibility = View.VISIBLE
        v.animate().translationX(dx.toFloat()).translationY(dy.toFloat())
            .alpha(1f).setStartDelay(delay).setDuration(220).start()
    }

    private fun animateItemIn(v: View, delay: Long) {
        v.animate().translationX(0f).translationY(0f).alpha(0f)
            .setStartDelay(delay).setDuration(220)
            .withEndAction { v.visibility = View.INVISIBLE }.start()
    }

    override fun onResume() {
        super.onResume()
        // 悬浮窗服务收割到「完成使命」的倒计时后拉起本界面，这里接住标题清单去弹提示
        intent.getStringArrayListExtra(EXTRA_MISSION_DONE)?.let { titles ->
            if (titles.isNotEmpty()) pendingMissionTitles.addAll(titles)
            intent.removeExtra(EXTRA_MISSION_DONE)
        }
        // 屏幕常亮开关：开启时本应用在前台保持屏幕常亮不锁屏
        ScreenKeepOn.apply(this)
        // 从「允许安装未知应用」设置页返回后，继续之前挂起的安装
        UpdateManager.consumePendingInstall(this)
        // 已经进到 App 了，清掉通知栏上的更新提醒
        UpdateNotifier.cancel(this)
        loadData()
        // v1.0.0.103：更新期间从视频播放页 / 后台回来，按落盘快照恢复进度，
        // 不再出现「回到主界面进度行空了、像是自动退出了更新状态」。
        if (VideoLibraryUpdater.isBusy()) {
            val s = VideoLibraryUpdater.snapshot(this)
            if (s.running) {
                updatingStatusText = s.status.ifEmpty { "正在更新素材…" }
                updatingDone = s.done
                updatingTotal = s.total
                updatingIndex = if (s.index > 0) s.index else 1
                updatingCount = s.count
                if (updatingRowId.isBlank()) {
                    updatingRowId = data.firstOrNull { it.timerDurationMillis > 0L }?.id ?: ""
                }
            }
        }
        rebuildList()
        try {
            registerReceiver(dataChangedReceiver, IntentFilter(CountdownService.ACTION_DATA_CHANGED))
        } catch (e: Throwable) {
            android.util.Log.w("MainActivity", "registerReceiver: ${e.message}")
        }
        // v1.0.0.110：先撤再排，保证队列里只有一个 tick。
        // 半透明提示页（UpdateActivity）盖上来只触发 onPause、不触发 onStop，
        // 走秒仍在跑；返回时 onResume 会再进来，不撤旧的可能排进两条导致双倍速走秒。
        tickHandler.removeCallbacks(tickRunnable)
        tickHandler.post(tickRunnable)
        startMsTick()
        // 首次使用（或权限缺失且存在可见倒计时时）引导开启悬浮窗权限；
        // 无论有没有悬浮窗权限都要走一遍 syncService：锁屏通知不受悬浮窗权限限制，也得照常维护。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(this) && data.any { it.isVisible }
        ) {
            assistOverlayPermission()
        }
        syncService()
        // 回到前台也补一次：漏掉的吃药提醒立刻补发（同一天只会发一次）
        MedicineReminder.catchUp(this)
        // 通知收不到时，用户往往根本不知道是哪一环被关了（权限 / 渠道 / 后台限制都是静默失败）。
        // 进 App 就悄悄查一次，有问题才弹，且一天最多一次、累计最多三次。
        NotifyGuard.warnIfBlocked(this)
    }

    override fun onPause() {
        try {
            unregisterReceiver(dataChangedReceiver)
        } catch (e: Throwable) {
            // 未注册时忽略
        }
        // v1.0.0.110：走秒不停在 onPause。更新提示页是半透明 Activity，盖上来时
        // 本页只走 onPause、不 onStop，人还能透过遮罩看到列表 —— 这时倒计时必须照常走秒。
        // 真正的停表挪到 onStop（离开 App / 被不透明页面完全盖住）再做。
        // 离开前台就清掉常亮 Flag，避免关掉开关后 Flag 残留在已暂停的窗口上
        ScreenKeepOn.onPause(this)
        super.onPause()
    }

    override fun onStop() {
        // v1.0.0.110：第一次真正不可见时才停表。此前在 onPause 停，
        // 导致半透明更新提示页弹出时主界面倒计时被冻住（透过遮罩能看到数字不动）。
        tickHandler.removeCallbacks(tickRunnable)
        stopMsTick()
        super.onStop()
        // 回到前台 onResume 会重新 post / startMsTick，不用在这里恢复。
    }

    @Suppress("DEPRECATION")
    private fun isServiceRunning(): Boolean {
        val mgr = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        for (s in mgr.getRunningServices(Int.MAX_VALUE)) {
            if (CountdownService::class.java.name == s.service.className) return true
        }
        return false
    }

    /** 首次使用协助：引导用户开启“显示在其他应用上层”权限。 */
    private fun assistOverlayPermission() {
        if (overlayDialog?.isShowing == true) return
        overlayDialog = AlertDialog.Builder(this)
            .setTitle("需要先开「显示在其他应用上层」这个权限呀")
            .setMessage("悬浮窗需要「显示在其他应用上层」这个权限，才能在屏幕最上层显示哦。\n\n请点「去设置看看」，在列表里找到本应用「倒计时」打开开关，返回就会自动显示悬浮窗啦。")
            .setPositiveButton("去设置看看") { _, _ ->
                val i = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivityForResult(i, REQ_OVERLAY)
            }
            .setNegativeButton("等会儿", null)
            .show()
    }

    /**
     * 按当前数据自动管理悬浮窗服务（无需手动启动/停止按钮）：
     * - 有权限且有可见倒计时 → 未运行则启动，已运行则刷新最新数据；
     * - 只开着「锁屏通知显示」、没有可见倒计时 → 服务也得起，否则退到后台没人每秒刷新锁屏通知；
     * - 两者都没有 → 停止服务，避免常驻通知。
     *
     * 悬浮窗服务顺带负责刷新锁屏通知（都在同一个 tick 里），所以这里只要把服务拉起来就行。
     *
     * @param force 添加 / 编辑返回时传 true：不等「有没有悬浮窗权限」这一关也直接推一次刷新
     *               —— 服务里的 rebuildFloaters() 自己会判 canDrawOverlay()，不会白建窗；
     *               这样新加的可见倒计时在保存返回这一瞬间就出窗，改过的条目当场刷新。
     */
    private fun syncService(force: Boolean = false) {
        val hasVisible = data.any { it.isVisible }
        val lockOn = LockScreenClock.isOn(this)
        if (!hasVisible && !lockOn) {
            if (isServiceRunning()) stopService(Intent(this, CountdownService::class.java))
            return
        }
        val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        // 悬浮窗缺权限会先引导，但**锁屏通知不吃悬浮窗权限**：
        // 没悬浮窗权限 + 有可见倒计时 + 锁屏开关开 → 服务照样得起，锁屏那边照常走秒。
        if (hasVisible && !canOverlay && !lockOn) return
        if (!isServiceRunning()) {
            val i = Intent(this, CountdownService::class.java)
            i.action = CountdownService.ACTION_START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
        } else if (force || (hasVisible && canOverlay)) {
            val ri = Intent(this, CountdownService::class.java)
            ri.action = CountdownService.ACTION_REFRESH
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(ri) else startService(ri)
        }
        // 不管走哪条路都补刷一次锁屏通知（幂等，下一跳会重新对齐整秒）
        try {
            LockScreenClock.updateAll(this, data)
        } catch (_: Throwable) {
            // 通知发不出去也不该卡住主界面
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_OVERLAY) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                syncService()
            }
        } else if (requestCode == REQ_SOUND) {
            // 提示音选完即存：数据、列表、悬浮窗 / 锁屏三样一起跟上
            loadData()
            rebuildList()
            syncService(true)
        } else if (requestCode == REQ_EDIT) {
            loadData()
            rebuildList()
            // 保存返回就把最新数据推给悬浮窗 / 锁屏：新窗当场建好、当场刷最新数字，不等下一跳
            syncService(true)
        }
    }

    /** 当前查找词（未初始化或空白时视为不筛选）。 */
    private fun searchKeyword(): String =
        if (::searchEt.isInitialized) searchEt.text.toString().trim() else ""

    /** 当前应在主界面列出的倒计时：名称包含查找词的全部匹配，忽略大小写。 */
    private fun visibleCountdowns(): List<Countdown> {
        val q = searchKeyword()
        return if (q.isEmpty()) data else data.filter { it.title.contains(q, ignoreCase = true) }
    }

    /**
     * 用数据重建整个列表（数据变化/进入编辑返回后调用；每秒刷新仅更新时间文本，不重建）。
     * v1.0.0.123（versionCode 270）：下拉框开着时绝不重建 / 收面板——
     * 每秒走秒时钟、悬浮窗回传或内置目标滚动引发的刷新一律挂起，等用户挑完或点外面收起面板再做；
     * 挂起期间照常刷新当前行的时间与备注，倒计时数字不会停住。
     */
    fun rebuildList() {
        refreshDefaultOrderBtn()
        if (pickPopup?.isShowing == true) {
            rebuildPending = true
            val now = AlignedClock.now()
            for (i in 0 until listContainer.childCount) {
                (listContainer.getChildAt(i) as? CountdownRow)?.run {
                    refreshTime(now)
                    refreshRemark()
                }
            }
            return
        }
        dismissPickPopup(flushPending = false)
        rebuildListNow()
    }

    /** 真正重建列表视图（仅在没有任何下拉面板开着时调用）。 */
    private fun rebuildListNow() {
        rebuildPending = false
        listContainer.removeAllViews()
        val shown = visibleCountdowns()
        for (c in shown) {
            val row = CountdownRow(this)
            row.bind(c)
            listContainer.addView(row)
        }
        val q = searchKeyword()
        if (q.isNotEmpty() && shown.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "没有找到名称包含「$q」的倒计时"
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, 48, 0, 48)
                setTextColor(Color.parseColor(
                    if (BuildConfig.FLAVOR == "eink") "#99000000" else "#B8E8F0"
                ))
            })
        }
    }

    // ---------------- 拖动排序编排 ----------------

    data class DragInfo(
        val c: Countdown,
        var fromIndex: Int,
        /** v273：拖动中其它行让位后的目标落点（即松手后拖动项在 data 中的下标）。 */
        var slot: Int,
        /** 跟随手指的「浮层」：内容与原条目完全相同的整层卡片。 */
        val ghost: CountdownRow,
        val grabOffsetY: Int,
        val row: CountdownRow,
        /** 相邻两行的布局间距（行高 + marginBottom），用于让位平移。 */
        val pitch: Int
    )

    /**
     * 长按启动拖动：整层跟随手指。
     *
     * 以前是「对条目截图 + 原地留一个虚化副本」，结果看起来条目被劈成了两层。
     * 现在改为新建一个内容完全相同的 CountdownRow 放到最上层的 dragLayer 上，
     * 原条目转为不可见但仍占位（列表不跳动）——手指上的就是完整的一层卡片，
     * 而且它是真实视图、仍在走秒，不是一张静止的截图。
     *
     * 注意：浮层必须在 ACTION_DOWN 之后才加入。ViewGroup 的触摸目标在 DOWN 时就已确定，
     * 之后再加 View 不会抢走原条目正在进行的触摸序列（不会因为 removeView 被 ACTION_CANCEL 打断）。
     */
    fun beginDrag(row: CountdownRow, c: Countdown, pointerY: Int) {
        // 查找过滤时列表是 data 的子集，视图下标与 data 下标不再一一对应，禁用拖动排序
        if (searchKeyword().isNotEmpty()) return
        try {
            row.front.translationX = 0f // 还原横向滑动，保证浮层从正位出发
            row.setActionsRevealed(false) // 拖动时底层按钮不参与绘制
            val w = row.width
            val h = row.height
            if (w <= 0 || h <= 0) return

            val layerLoc = IntArray(2)
            dragLayer.getLocationOnScreen(layerLoc)
            val rowLoc = IntArray(2)
            row.getLocationOnScreen(rowLoc)

            val ghost = CountdownRow(this)
            ghost.bind(c)
            dragLayer.removeAllViews()
            dragLayer.addView(ghost, FrameLayout.LayoutParams(w, h))
            dragLayer.visibility = View.VISIBLE
            // x/y 用相对 dragLayer 的坐标（dragLayer 原点未必是屏幕原点）
            ghost.x = (rowLoc[0] - layerLoc[0]).toFloat()
            ghost.y = (rowLoc[1] - layerLoc[1]).toFloat()
            // v1.0.0.123（versionCode 273）：拖拽浮层的颜色、文字、按钮与外观完全保持原样，
            // 只把排序交互改为图中表格拖拽同款（其它行实时让位、松手即落位）。
            ghost.alpha = 0.96f
            ghost.scaleX = 1.03f
            ghost.scaleY = 1.03f

            row.setDragging(true) // 原位隐藏但仍占位，让位动画以它为锚
            val grabOffsetY = pointerY - rowLoc[1]
            val fromIndex = data.indexOfFirst { it.id == c.id }
            // 相邻两行的真实行距（含 item_countdown.xml 的 marginBottom）
            val fallbackPitch = h + (10 * resources.displayMetrics.density).toInt()
            val pitch = if (listContainer.childCount > 1) {
                val p = listContainer.getChildAt(1).top - listContainer.getChildAt(0).top
                if (p > 0) p else fallbackPitch
            } else fallbackPitch
            dragInfo = DragInfo(c, fromIndex, fromIndex, ghost, grabOffsetY, row, pitch)
        } catch (e: Throwable) {
            android.util.Log.w("MainActivity", "beginDrag: ${e.message}")
            dragInfo = null
        }
    }

    /** 拖动中：卡片跟手 + 其它行实时让位，松手即落在当前空位（颜色与内容不变）。 */
    fun dragMove(pointerY: Int) {
        val info = dragInfo ?: return
        try {
            val layerLoc = IntArray(2)
            dragLayer.getLocationOnScreen(layerLoc)
            info.ghost.y = (pointerY - layerLoc[1] - info.grabOffsetY).toFloat()

            // 接近列表上/下边缘时自动滚动
            val svLoc = IntArray(2)
            scrollView.getLocationOnScreen(svLoc)
            val top = svLoc[1]
            val bottom = top + scrollView.height
            if (pointerY < top + 80) scrollView.scrollBy(0, -24)
            else if (pointerY > bottom - 80) scrollView.scrollBy(0, 24)

            // v1.0.0.123（versionCode 273）：按「拖动项中心」与各行原始布局中线比较，
            // 得出当前空位 slot；跨过中线就让其它行顺次平移一行实时让位（图中表格同款），
            // 只改排序效果，不改拖拽的颜色与卡片内容。
            // child.top 是原始布局位置、不受 translationY 影响，避免让位动画期间来回抖动。
            val contLoc = IntArray(2)
            listContainer.getLocationOnScreen(contLoc)
            val ghostCenterRelY = pointerY - info.grabOffsetY + info.ghost.height / 2f - contLoc[1]
            var slot = 0
            for (i in 0 until listContainer.childCount) {
                val child = listContainer.getChildAt(i) ?: continue
                val center = child.top + child.height / 2f
                if (ghostCenterRelY > center) slot = i + 1
            }
            slot = slot.coerceIn(0, maxOf(0, data.size - 1))
            if (slot != info.slot) {
                info.slot = slot
                applyDragShift(info)
            }
        } catch (e: Throwable) {
            android.util.Log.w("MainActivity", "dragMove: ${e.message}")
        }
    }

    /** 让位动画：除原位行（INVISIBLE 占位）外，落在拖动项与原位之间的行按真实行高平移让位。 */
    private fun applyDragShift(info: DragInfo) {
        val from = info.fromIndex
        val slot = info.slot
        val children = ArrayList<View>()
        for (i in 0 until listContainer.childCount) children.add(listContainer.getChildAt(i))
        // 每行实际占位高度（含 marginBottom）：等高行等价于一个行距，
        // 有备注 / 进度行的卡片高度不同时也能精确让位、不重叠不留缝。
        val spans = ArrayList<Int>()
        for (i in children.indices) {
            val v = children[i]
            val lp = v.layoutParams as? LinearLayout.LayoutParams
            spans.add(if (lp != null) v.measuredHeight + lp.bottomMargin else v.height + info.pitch)
        }
        for (i in children.indices) {
            val child = children[i]
            var dy = 0f
            when {
                i == from -> Unit
                from < i && i <= slot -> {
                    var sum = 0
                    for (k in from until i) sum += spans[k]
                    dy = -sum.toFloat()
                }
                slot <= i && i < from -> {
                    var sum = 0
                    for (k in i until from) sum += spans[k]
                    dy = sum.toFloat()
                }
            }
            child.animate().cancel()
            child.animate().translationY(dy)
                .setDuration(140L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    /** 松手：按落点把拖动项移动到目标位置并落盘。 */
    fun endDrag() {
        val info = dragInfo ?: return
        try {
            dragLayer.removeAllViews()
            dragLayer.visibility = View.GONE

            val from = info.fromIndex
            // slot 就是让位后空出来的那个视觉槽位，removeAt 后直接插到 slot 即严格对齐
            val to = info.slot.coerceIn(0, maxOf(0, data.size))
            val moved = from in data.indices && from != to
            if (moved) {
                val removed = data.removeAt(from)
                data.add(to.coerceIn(0, data.size), removed)
            }
            // 拖的是内置项：把拖完的内置顺序记成「自定义排序」，
            // 这样下次打开还是这个顺序，而出厂顺序（defaultBuiltInOrder）一个字没动
            if (info.c.isBuiltIn()) saveCustomBuiltInOrder()
            // v1.0.0.123（versionCode 275）：只有「拖动内置倒计时并改位」才记自定义排序标记，
            // 供主界面与「找回倒计时」框精确控制「主界面默认排序」按钮显隐；
            // 拖完若内置相对顺序已符合默认排序，标记自动清掉、按钮立即隐藏；
            // 只拖普通倒计时不会动这个标记。
            if (info.c.isBuiltIn() && moved) {
                orderPrefs.edit().putBoolean("custom_order_used", !isDefaultBuiltInOrder()).apply()
            }
            // 拖的只是普通倒计时：内置顺序照旧（applyBuiltInOrder 里比对着，不会白动）
            applyBuiltInOrder()
            CountdownStore.save(this, data)
            // 关键：触摸事件派发过程中改动视图树（removeAllViews/addView）会让
            // 框架层在遍历子 View 时崩溃。故延到下一帧再重建列表。
            // 期间保持其它行的让位 translationY、原位行继续 INVISIBLE，
            // 下一帧按新 data 顺序重建后正好落在松手位置，不会先弹回再跳过去。
            info.row.resetDragState()
            refreshDefaultOrderBtn()
            listContainer.post { rebuildList() }
        } catch (e: Throwable) {
            android.util.Log.w("MainActivity", "endDrag: ${e.message}")
        }
        dragInfo = null
    }

    // ---------------- v156：三颗按钮的下拉面板 ----------------

    /**
     * 收掉当前开着的那一层下拉面板；收完再补做期间挂起的列表重建。
     * showPickPopup() 开头复用这一层时传 flushPending=false，免得把新锚点所在行先摘掉。
     */
    private fun dismissPickPopup(flushPending: Boolean = true) {
        val p = pickPopup
        pickPopup = null
        runCatching { p?.dismiss() }
        if (flushPending && rebuildPending) {
            rebuildPending = false
            rebuildListNow()
        }
    }

    /**
     * 在 [anchor] 正下方弹一层下拉面板 —— 卡片上的「显示模式 / 动画 / 颜色」三颗按钮共用这一个。
     *
     * @param anchor 触发它的那颗按钮（面板贴着它下方、同宽展开）
     * @param items 可选项：每项 = 圆点颜色 + 文案
     * @param checked 当前选中第几项（-1 = 一项都没选中）
     * @param onPick 挑中第几项（角标）时回调，落库 / 重建列表 / 同步悬浮窗由调用方自己收尾
     */
    /**
     * 在 [anchor] 正下方弹一层下拉面板 —— 卡片上的「显示模式 / 动画 / 颜色」三颗按钮共用这一个。
     *
     * v157 修的是「下拉框里只剩一个色块、名字全没了」：
     * 名字那格以前没写 layoutParams，addView 拿到的默认参数宽度是 MATCH_PARENT，
     * 而横向 LinearLayout 在父容器宽度非精确（wrap_content 测量）时会把 MATCH_PARENT 的子项
     * 直接分到 0 —— 名字被挤没了，只剩圆点色块。现在名字显式 WRAP_CONTENT，
     * 面板宽度也按最长的那条名字量出来（不窄于按钮、不超过屏幕），位置还会避开屏幕边缘。
     *
     * @param anchor 触发它的那颗按钮（面板贴着它下方、同宽展开）
     * @param items 可选项：每项 = 圆点颜色 + 文案
     * @param checked 当前选中第几项（-1 = 一项都没选中）
     * @param directInputMax >0 时在面板顶部放一个数字输入框，可直接输入 1～该上限（v1.0.0.82）
     * @param onDirectInput 直接输入合法数字后的回调，收到的是数字本身而不是列表角标
     * @param onPick 挑中第几项（角标）时回调，落库 / 重建列表 / 同步悬浮窗由调用方自己收尾
     */
    private fun showPickPopup(
        anchor: View,
        items: List<Pair<Int, String>>,
        checked: Int,
        directInputMax: Int = 0,
        onDirectInput: ((Int) -> Unit)? = null,
        onPick: (Int) -> Unit
    ) {
        dismissPickPopup(flushPending = false)
        val d = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val margin = (8 * d).toInt()
        val rowPadH = (12 * d).toInt()
        val rowPadV = (7 * d).toInt()
        val dotW = (14 * d).toInt()
        val gap = (8 * d).toInt()

        // 先量一遍最长的名字：面板宽度就按它算，别再窄到把字裁掉。
        // v1.0.0.81：数字可挑到 9999，项数上千时只抽样几项量宽，别造几千个 TextView 卡界面。
        var textW = 0
        val probeIdx = if (items.size <= 64) {
            items.indices
        } else {
            (0 until 12) + checked.coerceIn(0, items.size - 1) + (items.size - 12 until items.size)
        }
        for (i in probeIdx) {
            if (i < 0 || i >= items.size) continue
            val kv = items[i]
            val probe = TextView(this).apply {
                text = kv.second + if (i == checked) " ✓" else ""
                textSize = 13f
                setTextColor(0xFFEAF6FF.toInt())
            }
            probe.measure(
                View.MeasureSpec.makeMeasureSpec(screenW - (40 * d).toInt(), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            textW = maxOf(textW, probe.measuredWidth)
        }
        val wantW = (textW + dotW + gap + rowPadH * 2 + (10 * d)).toInt()
        val maxW = (screenW - margin * 2).coerceAtLeast((96 * d).toInt())
        val w = minOf(maxOf(wantW, (anchor.width + (8 * d)).toInt()), maxW)
        val maxH = (screenH * 0.5f).toInt().coerceAtLeast((160 * d).toInt())

        // v1.0.0.82：数字下拉框顶部加「直接输入」——上千项不用一路滑，打完数字点「使用」即可。
        // 只有计时器的数字框传 directInputMax > 0；模式 / 颜色 / 单位等下拉框完全不受影响。
        val directHeader: View? = if (directInputMax > 0 && onDirectInput != null) {
            val input = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                imeOptions = EditorInfo.IME_ACTION_DONE
                hint = "直接输入 1～$directInputMax"
                setHintTextColor(Color.parseColor("#88B9D6E8"))
                setTextColor(0xFFEAF6FF.toInt())
                textSize = 13f
                isSingleLine = true
                setBackgroundResource(R.drawable.glass_chip)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val useBtn = Button(this).apply {
                text = "使用"
                textSize = 13f
                setTextColor(Color.parseColor("#00FFFF"))
                setBackgroundResource(R.drawable.glass_chip)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) }
                setOnClickListener {
                    val n = input.text?.toString()?.trim()?.toIntOrNull()
                    if (n == null || n < 1 || n > directInputMax) {
                        Toast.makeText(
                            this@MainActivity,
                            "请输入 1～$directInputMax 之间的数字",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        dismissPickPopup()
                        onDirectInput(n)
                    }
                }
            }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_UNSPECIFIED) {
                    useBtn.performClick()
                    true
                } else false
            }
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(4))
                addView(input)
                addView(useBtn)
            }
        } else null
        val headerH = if (directHeader == null) 0 else {
            directHeader.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            directHeader.measuredHeight
        }
        fun withHeader(content: View, fill: Boolean): View {
            if (directHeader == null) return content
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.glass_card_strong)
                elevation = 8f
                addView(directHeader, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                addView(content, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    if (fill) 0 else LinearLayout.LayoutParams.WRAP_CONTENT,
                    if (fill) 1f else 0f
                ))
            }
        }

        // v1.0.0.81：项数多（例如「年」1～9999）时改 ListView，行 View 复用，
        // 不会为几千项各建一行；样式、勾选标记、点击回调都与小列表一致。
        if (items.size > 120) {
            val labels = items.mapIndexed { i, kv -> kv.second + if (i == checked) " ✓" else "" }
            val lv = ListView(this).apply {
                // v1.0.0.82：有输入框时玻璃底由外层容器统一画，列表自己只负责滚动。
                if (directHeader == null) {
                    setBackgroundResource(R.drawable.glass_card_strong)
                    elevation = 8f
                }
                divider = ColorDrawable(Color.parseColor("#22EAF6FF"))
                dividerHeight = 1
                adapter = object : ArrayAdapter<String>(this@MainActivity, 0, labels) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val row = convertView ?: LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(rowPadH, rowPadV, rowPadH, rowPadV)
                            addView(View(context).apply {
                                layoutParams = LinearLayout.LayoutParams(dotW, dotW)
                            })
                            addView(TextView(context).apply {
                                textSize = 13f
                                setTextColor(0xFFEAF6FF.toInt())
                                setSingleLine(true)
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                )
                            })
                            tag = arrayOf(getChildAt(0), getChildAt(1))
                        }
                        @Suppress("UNCHECKED_CAST")
                        val holder = row.tag as Array<View>
                        holder[0].setBackgroundColor(items[position].first)
                        (holder[1] as TextView).text = labels[position]
                        return row
                    }
                }
                setOnItemClickListener { _, _, position, _ ->
                    dismissPickPopup()
                    onPick(position)
                }
            }
            // 打开时滚到当前选中值附近，例如默认 5 分钟就直接看到 5
            lv.post { lv.setSelectionFromTop((checked - 2).coerceAtLeast(0), 0) }
            val loc = IntArray(2)
            anchor.getLocationOnScreen(loc)
            val x = loc[0].coerceIn(margin, maxOf(margin, screenW - w - margin))
            val popup = PopupWindow(withHeader(lv, true), w, maxH, true)
            popup.isOutsideTouchable = true
            popup.setOnDismissListener {
                if (pickPopup === popup) {
                    pickPopup = null
                    if (rebuildPending) {
                        rebuildPending = false
                        rebuildListNow()
                    }
                }
            }
            popup.showAsDropDown(anchor, x - loc[0], (2 * d).toInt())
            pickPopup = popup
            return
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.glass_card_strong)
            elevation = 8f
        }
        items.forEachIndexed { i, kv ->
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dotW, dotW)
                background = ColorDrawable(kv.first)
            }
            val label = TextView(this).apply {
                text = kv.second + if (i == checked) " ✓" else ""
                textSize = 13f
                setTextColor(0xFFEAF6FF.toInt())
                setSingleLine(true)
                // ⚠️ v157：这一行是「下拉框只剩色块」的根因 —— 不写这行就用默认参数
                //    （宽度 MATCH_PARENT），名字会被量成 0 宽。
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(rowPadH, rowPadV, rowPadH, rowPadV)
                addView(dot)
                addView(label)
                setOnClickListener { dismissPickPopup(); onPick(i) }
            }
            panel.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val rawH = panel.measuredHeight
        // v1.0.0.80：项数多时给面板加滚动，最高约半屏，别把整屏都盖住。
        // v1.0.0.82：顶部多了输入框，列表可用高度要扣掉输入框那一截。
        val usableH = maxH - headerH
        val content: View
        val panelH: Int
        val needScroll = rawH > usableH
        if (needScroll) {
            panel.setBackgroundResource(0)
            val sv = ScrollView(this).apply {
                setBackgroundResource(R.drawable.glass_card_strong)
                elevation = 8f
                addView(panel, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
            }
            content = sv
            panelH = maxH
        } else {
            content = panel
            panelH = rawH + headerH
        }

        // v1.0.0.80：改用 showAsDropDown 贴着触发按钮弹，间距只有 2dp。
        // 之前用 showAtLocation(NO_GRAVITY) 传屏幕坐标，在对话框这类子窗口里
        // 坐标基准会偏一大截，年/月/日那层面板就飘到按钮下方很远的地方。
        // showAsDropDown 用锚点自己的窗口坐标，还会自动在下方放不下时翻到上方。
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val x = loc[0].coerceIn(margin, maxOf(margin, screenW - w - margin))
        val popup = PopupWindow(withHeader(content, needScroll), w, panelH, true)
        popup.isOutsideTouchable = true
        popup.setOnDismissListener {
            if (pickPopup === popup) {
                pickPopup = null
                if (rebuildPending) {
                    rebuildPending = false
                    rebuildListNow()
                }
            }
        }
        popup.showAsDropDown(anchor, x - loc[0], (2 * d).toInt())
        pickPopup = popup
    }

    // ---------------- 各按钮动作（供列表项回调） ----------------

    fun onShowToggle(c: Countdown) {
        c.isVisible = !c.isVisible
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /**
     * 收割已归零的「华都云境悦府12~20日倒计时」：删除该倒计时（主界面与悬浮窗同步消失），
     * 并记下已完成使命（之后不再自动补齐）。删完弹「xx倒计时已完成使命，现停止运行并已删除该倒计时！请谅解！」。
     */
    private fun reapCompletedMissions() {
        val removed = CountdownStore.reapCompletedMissions(this, data)
        if (removed.isEmpty()) return
        // v199：11/22 两档归零被删后，顺手收掉那条「每 X 提醒一次」的闹钟
        PickupReminder.sync(this, force = true)
        for (c in removed) pendingMissionTitles.add(c.title)
        rebuildList()
        syncService()
        showMissionDoneDialogIfAny()
    }

    /** 若有待提示的「完成使命」标题，用与其他提示框同一套玻璃风格弹出来，弹完清空。 */
    private fun showMissionDoneDialogIfAny() {
        if (pendingMissionTitles.isEmpty()) return
        val titles = ArrayList(pendingMissionTitles)
        pendingMissionTitles.clear()
        val body = if (titles.size == 1) {
            "${titles[0]}已完成使命，现停止运行并已删除该倒计时！请谅解！"
        } else {
            val sb = StringBuilder("以下倒计时已完成使命，现停止运行并已删除该倒计时！请谅解！\n")
            for (t in titles) sb.append("· $t\n")
            sb.toString().trimEnd()
        }
        UpdateManager.showStyledDialog(
            activity = this,
            title = "已完成使命",
            positiveText = "好的",
            negativeText = null
        ) { host ->
            val tv = TextView(this)
            tv.text = body
            tv.setTextColor(Color.parseColor("#FFE4EEFF"))
            tv.textSize = 14f
            tv.setLineSpacing(0f, 1.45f)
            tv.setShadowLayer(2f, 0f, 1f, Color.parseColor("#CC000000"))
            tv.setPadding(dp(4), dp(6), dp(4), dp(6))
            host.addView(tv)
        }
    }

    /** v177：华都云境悦府购买正计时的「暂停 / 开始」：点一下翻转状态，主界面与悬浮窗同步刷新。 */
    fun onPauseToggle(c: Countdown) {
        if (c.builtIn != BuiltIn.HUADU_BUY) return
        c.togglePause()
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /**
     * v1.0.0.88：卡片「联网」按钮 —— 从网络把新素材下载到私有目录替换内置片段。
     * 进度实时刷在卡片上，点那行可在「已下载 / 总量」和百分比之间切换。
     */
    fun onVideoNetwork(row: CountdownRow) {
        if (VideoLibraryUpdater.isBusy()) {
            Toast.makeText(this, "视频素材正在更新中，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        updatingRowId = row.boundId
        updatingStatusText = "正在连接素材服务器…"
        updatingDone = 0L
        updatingTotal = 0L
        updatingIndex = 1
        updatingCount = TimerVideoClips.FULL.size
        row.updatePercent = false
        // v1.0.0.102：先给一个明确的起始状态，连接 / 探测 / 校验阶段也一直有进度可见
        row.updateStatusText = updatingStatusText
        row.updateTv.setOnClickListener {
            row.updatePercent = !row.updatePercent
            row.renderUpdateProgress()
        }
        row.showUpdateProgress(0L, 0L, 1, TimerVideoClips.FULL.size)
        var lastPost = 0L
        var lastIndex = 0
        VideoLibraryUpdater.update(this,
            onProgress = { done, total, index, count ->
                // v1.0.0.100：页面退出后忽略回调，不再 post 到已销毁的 View（退出闪退的一条路径）
                if (!isFinishing && !isDestroyed) {
                    // 64KB 一回调太密，限到 ~80ms 一刷；换段时立刻刷，进度仍看得见实时变化
                    val now = System.currentTimeMillis()
                    if (index != lastIndex || now - lastPost >= 80L) {
                        lastIndex = index
                        lastPost = now
                        tickHandler.post {
                            if (!isFinishing && !isDestroyed) {
                                // v1.0.0.103：状态存在 Activity，行被 rebuildList 换掉也能恢复
                                updatingDone = done
                                updatingTotal = total
                                updatingIndex = index
                                updatingCount = count
                                updatingRow?.showUpdateProgress(done, total, index, count)
                            }
                        }
                    }
                }
            },
            onDone = { ok, message ->
                tickHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        val id = updatingRowId
                        val r = updatingRow
                        if (r != null) {
                            r.updateTv.visibility = View.VISIBLE
                            r.updateStatusText = ""
                            r.updateTv.text = message
                        }
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                        tickHandler.postDelayed({
                            if (!isFinishing && !isDestroyed && updatingRowId == id) {
                                updatingRow?.let { row ->
                                    row.updateTv.visibility = View.GONE
                                    row.updateStatusText = ""
                                }
                                updatingRowId = ""
                                updatingStatusText = ""
                            }
                        }, 4000L)
                    }
                }
            },
            // v1.0.0.102：连接 / 探测 / 校验 / 换名每个阶段都刷一行状态，
            // 不再出现「点了联网但一行进度都看不到」的空窗期。
            onStatus = { status ->
                tickHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        updatingStatusText = status
                        updatingRow?.let { r ->
                            r.updateStatusText = status
                            r.renderUpdateProgress()
                        }
                    }
                }
            }
        )
    }

    /**
     * 计时器卡片按钮行点「视频」——随机相声 / 小品播到计时器结束为止（v1.0.0.89）。
     * 播放页从 APK 内置 / 联网更新过的 24 小时素材池里随机挑，不够长自动接下一段；
     * 字幕按真实语音逐字高亮；中途退出后回来可选继续播放或重新挑一段。
     */
    fun onVideo(c: Countdown) {
        if (c.targetTime <= System.currentTimeMillis()) {
            Toast.makeText(this, "计时器已经到点了", Toast.LENGTH_SHORT).show()
            return
        }
        fun launch(resume: Boolean) {
            if (!resume) {
                // 记下刚看过的那段，播放页挑新视频时优先避开它
                VideoTimerActivity.savedState(this, c.id)?.optString("url")?.let {
                    VideoTimerActivity.markLast(this, c.id, it)
                }
                VideoTimerActivity.clearSaved(this, c.id)
            }
            val intent = Intent(this, VideoTimerActivity::class.java).apply {
                putExtra(VideoTimerActivity.EXTRA_TITLE, c.title)
                putExtra(VideoTimerActivity.EXTRA_END_AT, c.targetTime)
                putExtra(VideoTimerActivity.EXTRA_ID, c.id)
                putExtra(VideoTimerActivity.EXTRA_RESUME, resume)
            }
            startActivity(intent)
        }
        // v1.0.0.86：上次中途退出 / 关闭过就先问一句，别一声不响从头重播。
        // v1.0.0.89：续播有效性重新按计时器结束时刻判断，不再用固定 24 小时会话。
        val saved = VideoTimerActivity.savedState(this, c.id)
        if (saved != null && saved.optLong("pos", 0L) > 0L && c.targetTime > System.currentTimeMillis()) {
            showResumeVideoDialog(::launch)
        } else {
            launch(false)
        }
    }

    /** 与「确定 / 取消」同款玻璃提示框：继续上次进度 or 重新播放新视频。 */
    private fun showResumeVideoDialog(launch: (Boolean) -> Unit) {
        var dialog: AlertDialog? = null
        val card = UpdateManager.buildStyledCard(
            activity = this,
            title = "继续播放视频？",
            positiveText = "继续播放",
            negativeText = "播放新视频",
            onPositive = { dialog?.dismiss(); launch(true) },
            onNegative = { dialog?.dismiss(); launch(false) },
            content = { host ->
                host.addView(TextView(this).apply {
                    text = "这个计时器的视频上次没播完。\n\n" +
                            "· 继续播放：从上次退出 / 关闭的位置接着看\n" +
                            "· 播放新视频：重新随机挑一段，从头播放"
                    setTextColor(Color.parseColor("#FFE4EEFF"))
                    textSize = 14f
                    setLineSpacing(0f, 1.45f)
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                })
            }
        )
        // v1.0.0.102：右上角加一个独立的关闭按钮。
        // 用 FrameLayout 把卡片套起来叠一个「×」，不动公共的 dialog_styled 布局，
        // 这样其它确认框 / 更新提示框的外观完全不受影响。
        val wrap = FrameLayout(this)
        wrap.addView(card.root, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val close = TextView(this).apply {
            text = "×"
            textSize = 24f
            setTextColor(Color.parseColor("#8FE3FF"))
            gravity = Gravity.CENTER
            contentDescription = "关闭"
        }
        wrap.addView(close, FrameLayout.LayoutParams(
            dp(36), dp(36), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(2), dp(2), 0)
        })
        close.setOnClickListener { dialog?.dismiss() }
        dialog = AlertDialog.Builder(this).setView(wrap).setCancelable(false).create()
        dialog?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog?.show()
        dialog?.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    /** 列表上点「显示模式」：弹出下拉框，在该条目可用的模式里直接挑一个（v156 起不再循环点）。 */
    fun onModePick(c: Countdown, anchor: View) {
        // 只剩一种显示模式时（例如每分钟），这颗按钮本身已经收起来了
        if (!CountdownFormatter.hasModeSwitch(c.builtIn)) return
        // 只在「该条目可用的模式」里列：当日倒计时跳过已下线的天数模式
        val modes = CountdownFormatter.availableModes(c.builtIn)
        if (modes.size < 2) return
        val items = modes.map { m -> 0xFF00FFFF.toInt() to CountdownFormatter.modeName(m, c.builtIn) }
        showPickPopup(anchor, items, modes.indexOf(c.displayMode)) { i ->
            val t = modes[i]
            if (t == c.displayMode) return@showPickPopup
            c.displayMode = t
            CountdownStore.save(this, data)
            rebuildList()
            syncService()
        }
    }

    /** 列表上点「动画」按钮：弹出下拉框，直接挑一种跳秒动画（v156 起不再循环点）。 */
    fun onAnimPick(c: Countdown, anchor: View) {
        val items = AnimStyle.NAMES.map { 0xFF00FFFF.toInt() to it }
        showPickPopup(anchor, items, c.animStyle) { i ->
            if (i == c.animStyle) return@showPickPopup
            c.animStyle = i
            CountdownStore.save(this, data)
            rebuildList()
            syncService()
        }
    }

    /** 列表上点「颜色」按钮：弹出下拉框，直接挑倒计时文字的主题色（列表与悬浮窗同帧生效）。 */
    fun onColorPick(c: Countdown, anchor: View) {
        val items = ThemeColors.NAMES.mapIndexed { i, n -> ThemeColors.ARGS[i] to n }
        showPickPopup(anchor, items, ThemeColors.ARGS.indexOfFirst { it == c.customColorArgb }) { i ->
            if (c.customColorArgb == ThemeColors.ARGS[i]) return@showPickPopup
            c.customColorArgb = ThemeColors.ARGS[i]
            CountdownStore.save(this, data)
            rebuildList()
            syncService()
        }
    }

    /**
     * 点「编辑」：内置项先弹一句说明。
     *
     * @param row 被点开的这一行（左滑操作层上的按钮才会传），提示框关掉时它要自己滑回原位。
     */
    fun onEdit(c: Countdown, row: CountdownRow? = null) {
        if (c.isBuiltIn()) {
            // 内置倒计时也能改（v1.0.0.9 起），只是先问一句：点「继续」才进编辑页。
            showBuiltInNotice(
                title = "要改内置倒计时吗",
                message = "「${c.title}」是系统自带的小内置倒计时，名字、颜色、显示模式、跳秒动画、提示音、备注、时刻都能照常改。\n改完它还是内置倒计时，只是开始按你选的那个时刻走，不再自己跳到下一个整点。\n点「继续」就进编辑页，想放一放就点「先不了」。",
                okText = "继续",
                onOk = { openEditor(c) },
                swipeRow = row
            )
        } else openEditor(c)
    }

    /** 点卡片上的提示音名称：直接开系统铃声选择器（只有普通倒计时和「固定目标」内置项才有这一颗）。 */
    fun onSound(c: Countdown) {
        val i = Intent(this, AddEditActivity::class.java)
        i.putExtra("id", c.id)
        i.putExtra("pickSoundOnly", true)
        startActivityForResult(i, REQ_SOUND)
    }

    /** 真正拉起编辑页（内置项会先弹上面的提示）。 */
    private fun openEditor(c: Countdown) {
        val i = Intent(this, AddEditActivity::class.java)
        i.putExtra("id", c.id)
        startActivityForResult(i, REQ_EDIT)
    }


    /**
     * 点「删除」：内置项先弹一句说明，普通项弹系统确认框。
     *
     * @param row 被点开的这一行（左滑操作层上的按钮才会传），确认框关掉时它要自己滑回原位。
     */
    fun onDelete(c: Countdown, row: CountdownRow? = null) {
        // 内置倒计时同样可以删除（v1.0.0.9 起），但删之前先跟用户说清楚：
        // 它一直是内置倒计时，收回列表后随时能「找回小内置」原样回来，点「继续」才收。
        if (c.isBuiltIn()) {
            showBuiltInNotice(
                title = "要收起内置倒计时吗",
                message = "「${c.title}」是系统自带的小内置倒计时，收起来只是暂时从列表里拿掉，它的内置身份一直都在。\n收起前会把你配好的东西（主题颜色、显示模式、跳秒动画、提示音、悬浮窗显隐这些）一起存成快照，之后点加号菜单里的「找回小内置」就能原样找回来。\n点「继续」就收起它，舍不得就点「先留着」。",
                okText = "继续",
                onOk = { removeBuiltInEntry(c) },
                swipeRow = row
            )
            return
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("要和倒计时说拜拜吗")
            .setMessage("要把「${c.title}」这个倒计时收起来吗？它会舍不得你呢～\n（收起后就不显示在列表里啦）")
            .setPositiveButton("好呀，收起") { _, _ -> removeEntry(c) }
            .setNegativeButton("先留着", null)
            .show()
        // 左滑点出来的删除框：点了「先留着」/按返回/点框外，这一行就滑回原位
        if (row != null) dlg.setOnDismissListener { row.closeIfOpen() }
    }

    /** 普通倒计时的删除（用户自己建的，无需额外确认）。 */
    private fun removeEntry(c: Countdown) {
        removeEntryQuiet(c)
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /** 只从内存里划掉一条，不落盘、不刷新（批量删完一次搞定，避免逐个重建列表）。 */
    private fun removeEntryQuiet(c: Countdown) {
        data.removeAll { it.id == c.id }
    }

    /** 内置倒计时的删除：存快照 + 记下类型不再自动补齐，之后「找回小内置」可原样还原。 */
    private fun removeBuiltInEntry(c: Countdown) {
        removeBuiltInEntryQuiet(c)
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }

    /** 内置项收起（不落盘不刷新）：给批量删除用。 */
    private fun removeBuiltInEntryQuiet(c: Countdown) {
        saveBuiltInBackup(c)
        markBuiltInRemoved(c.builtIn)
        removeEntryQuiet(c)
    }

    /**
     * 内置倒计时「改 / 删」前的说明提示：与「关于」页、更新提示同一套玻璃风格，
     * 只有点了「继续」才继续往下走（见 onEdit / onDelete）。
     *
     * @param swipeRow 从「左滑露出的按钮」触发时才传这一行：提示框一关（点「先不了」/按返回/
     *                 点框外），这一行就自己滑回原位，不留着敞着的操作层挡在下面。
     */
    private fun showBuiltInNotice(
        title: String,
        message: String,
        okText: String,
        onOk: () -> Unit,
        swipeRow: CountdownRow? = null
    ): AlertDialog {
        val dialog = UpdateManager.showStyledDialog(
            activity = this,
            title = title,
            positiveText = okText,
            negativeText = "先不了",
            onPositive = onOk
        ) { host ->
            val tv = TextView(this)
            tv.text = message
            tv.setTextColor(Color.parseColor("#FFE4EEFF"))
            tv.textSize = 14f
            tv.setLineSpacing(0f, 1.45f)
            tv.setShadowLayer(2f, 0f, 1f, Color.parseColor("#CC000000"))
            tv.setPadding(dp(4), dp(6), dp(4), dp(6))
            host.addView(tv)
        }
        if (swipeRow != null) dialog.setOnDismissListener { swipeRow.closeIfOpen() }
        return dialog
    }

    // ---------------- 内置倒计时的删除 / 恢复 ----------------

    /**
     * 内置倒计时的默认定义（顺序即列表里的展示顺序 = defaultBuiltInOrder）。
     * 「找回小内置」 dialogues 与恢复对话框的清单都按它排，不另存一份顺序。
     */
    private val builtInDefs: List<Triple<Int, String, String>> = defaultBuiltInOrder.map { t ->
        val info = builtInInfo[t]
        Triple(t, info?.first ?: "", info?.second ?: "")
    }

    /**
     * 删除内置倒计时时，把它的完整设置存成快照（JSON 字符串，存在 builtin_removed 里）。
     *
     * v1.0.0.123（versionCode 262）：新建的内置倒计时和出厂项共用同一个档位（默认每小时），
     * 所以每条都按「backup_{类型}_{id}」各自存一份；老 key「backup_{类型}」仍同步写一份，
     * 兼容老版本与按档位补齐的兜底路径。
     */
    private fun backupKey(type: Int, id: String): String =
        if (id.isNotEmpty()) "backup_${type}_$id" else "backup_$type"

    /**
     * 删除内置倒计时时，把它的完整设置存成快照（JSON 字符串，存在 builtin_removed 里），
     * 并逐条记下「类型:id」，供「找回小内置」原样插回列表。
     * 只存「设置」，不存目标时间——目标时间由系统按当日 / 当月 / 固定日期重算。
     */
    private fun saveBuiltInBackup(c: Countdown) {
        val json = CountdownStore.toJson(c).toString()
        removedPrefs.edit()
            .putString(backupKey(c.builtIn, c.id), json)
            .putString("backup_${c.builtIn}", json)
            .apply()
        removedEntryKeys.add(removedEntryKey(c.builtIn, c.id))
        saveRemovedEntryKeys()
    }

    /** 读出某个内置倒计时被删除时的设置快照；老版本删除的没有快照，返回 null。 */
    private fun loadBuiltInBackup(type: Int): Countdown? = loadBuiltInBackup(type, "")

    /**
     * 读出某条内置倒计时被删除时的设置快照。
     *
     * @param id 指定条目 id 就按「backup_{类型}_{id}」取；空表示只认老式的「backup_{类型}」那一份。
     *           老版本删的没有分 key，回落一下也能读出来。
     */
    private fun loadBuiltInBackup(type: Int, id: String): Countdown? {
        val json = if (id.isNotEmpty()) {
            removedPrefs.getString("backup_${type}_$id", null)
                ?: removedPrefs.getString("backup_$type", null)
        } else {
            removedPrefs.getString("backup_$type", null)
        } ?: return null
        return try {
            CountdownStore.parse(JSONObject(json))
        } catch (e: Exception) {
            null
        }
    }

    /** 记录「某个内置倒计时已被删除」，写盘持久化。 */
    private fun markBuiltInRemoved(type: Int) {
        if (!removedBuiltIns.add(type)) return
        removedPrefs.edit()
            .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
            .apply()
    }

    /**
     * 恢复已被删除的内置倒计时，可一次恢复多个。
     *
     * v1.0.0.123（versionCode 262）：改为「按条目」恢复，不再走 ensureBuiltInTimers() 的按档位补齐 ——
     * 出厂那条「每小时倒计时」通常会留在列表里，按档位补齐会被 `data.any { it.builtIn == type }`
     * 直接挡掉，导致删掉新建内置再找回时主界面列表里什么都没多出来。
     * 现在每条删除时都存了逐条快照，找回时按 id 把那条原样插回 data，列表立即出现。
     */
    private fun restoreBuiltIn(items: List<RestorableBuiltIn>) {
        var changed = false
        for (item in items) {
            if (item.id.isNotEmpty()) {
                val key = removedEntryKey(item.type, item.id)
                if (removedEntryKeys.remove(key)) changed = true
                if (data.any { it.id == item.id }) continue
                val backup = loadBuiltInBackup(item.type, item.id)
                    ?: loadBuiltInBackup(item.type)
                    ?: continue
                backup.id = item.id
                backup.builtIn = item.type
                if (backup.title.isBlank()) backup.title = item.title
                backup.finished = false
                backup.refreshBuiltInTarget()
                data.add(backup)
                changed = true
                // 该档位已无其它「被删条目」且列表里已有同档内置时，清掉旧的按档位删除标记
                if (removedEntryKeys.none { it.startsWith("${item.type}:") } &&
                    data.any { it.builtIn == item.type } &&
                    removedBuiltIns.remove(item.type)
                ) changed = true
            } else {
                // 老版本删除的、没有逐条快照：照旧按档位清标记 + 补齐
                if (removedBuiltIns.remove(item.type)) changed = true
                val def = builtInInfo[item.type] ?: continue
                if (ensureBuiltIn(item.type, def.first, def.second)) changed = true
            }
        }
        if (changed) {
            saveRemovedEntryKeys()
            removedPrefs.edit()
                .putStringSet("types", removedBuiltIns.map { it.toString() }.toSet())
                .apply()
            CountdownStore.save(this, data)
        }
        applyBuiltInOrder()
        rebuildList()
        syncService()
    }

    /**
     * 当前「不在列表里」的内置倒计时：
     * ① 逐条记下删除的内置项（新建内置 / 改名内置 / 出厂项，按快照里的名字列出）；
     * ② 老版本只有按档位删除标记、没有逐条快照的，照旧按档位补一条入口。
     * 为空表示出厂顺序里的内置倒计时都在列表里，此时不需要显示「恢复内置」。
     */
    private fun missingBuiltIns(): List<RestorableBuiltIn> {
        val out = ArrayList<RestorableBuiltIn>()
        for (key in removedEntryKeys) {
            val sep = key.indexOf(':')
            if (sep <= 0) continue
            val type = key.substring(0, sep).toIntOrNull() ?: continue
            if (type !in defaultBuiltInOrder) continue
            val id = key.substring(sep + 1)
            if (id.isEmpty() || data.any { it.id == id }) continue
            if (CountdownStore.isMissionDone(this, type)) continue
            val saved = loadBuiltInBackup(type, id) ?: continue
            val def = builtInInfo[type]
            val title = saved.title.takeIf { it.isNotBlank() } ?: def?.first ?: ""
            out.add(RestorableBuiltIn(type, id, title, def?.second ?: ""))
        }
        for (def in builtInDefs) {
            val t = def.first
            if (removedEntryKeys.any { it.startsWith("$t:") }) continue
            if ((t in removedBuiltIns || data.none { it.builtIn == t }) &&
                !CountdownStore.isMissionDone(this, t)
            ) {
                val saved = loadBuiltInBackup(t)
                val title = saved?.title?.takeIf { it.isNotBlank() } ?: def.second
                out.add(RestorableBuiltIn(t, "", title, def.third))
            }
        }
        return out
    }

    /**
     * v1.0.0.79：加号菜单里的「计时器」。
     * v1.0.0.80：数字从手输改成点开玻璃下拉框挑，单位下拉框紧贴按钮。
     * v1.0.0.81：数字范围跟着单位走 —— 年 1～9999 / 月 1～12 / 日 1～31 / 时·分·秒 1～60。
     * v1.0.0.82：数字下拉框顶部可直接输入数字（同样受当前单位范围约束），不必在长列表里滑。
     *
     * 弹同款玻璃确认框：下拉框挑数字或直接输入 + 下拉框挑 年 / 月 / 日 / 时 / 分 / 秒，
     * 下方实时预览「现在 + 这个时长」的精确结束时刻；点「确定」就按这个目标时刻
     * 新建一条普通倒计时（颜色 / 模式 / 动画 / 悬浮窗 / 提示音与其它倒计时完全一致），
     * 点「取消」什么也不做。计时器目标精确到秒，不会被普通倒计时的「对齐整分」改写。
     */
    private fun showTimerDialog() {
        val units = arrayOf("年", "月", "日", "时", "分", "秒")
        // v1.0.0.81：每个单位能挑的数字上限
        fun amountMaxFor(unit: Int): Int = when (unit) {
            0 -> 9999 // 年
            1 -> 12   // 月
            2 -> 31   // 日
            else -> 60 // 时 / 分 / 秒
        }

        // v1.0.0.81：每个单位能挑的数字范围（1～上限）
        fun amountOptionsFor(unit: Int): List<Int> = (1..amountMaxFor(unit)).toList()
        val calendarFields = intArrayOf(
            Calendar.YEAR, Calendar.MONTH, Calendar.DAY_OF_MONTH,
            Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND
        )
        val fmt = SimpleDateFormat("yyyy年MM月dd日 HH:mm:ss", Locale.getDefault())
        var unitIndex = 4 // 默认「分钟」
        var amount = 5    // 默认 5
        var timerDialogRef: AlertDialog? = null

        val amountBtn = TextView(this)
        val previewTv = TextView(this)
        val unitBtn = TextView(this)

        fun amountValue(): Int = amount

        fun targetOf(amount: Int, now: Long): Long {
            val cal = Calendar.getInstance()
            cal.timeInMillis = now
            cal.add(calendarFields[unitIndex], amount)
            return cal.timeInMillis
        }

        fun refreshPreview() {
            val value = amountValue()
            val ok = value > 0
            timerDialogRef?.findViewById<Button>(R.id.dialogPositive)?.isEnabled = ok
            if (!ok) {
                previewTv.text = "请选择一个计时时长"
                previewTv.setTextColor(Color.parseColor("#FFC6D5EF"))
                return
            }
            val target = targetOf(value, System.currentTimeMillis())
            previewTv.text =
                "将在 ${fmt.format(java.util.Date(target))} 结束\n" +
                        "（从现在起 ${value}${units[unitIndex]}后，精确到秒）"
            previewTv.setTextColor(Color.parseColor("#FFEAF6FF"))
        }

        fun applyAmountLabel() {
            amountBtn.text = "$amount ▾"
        }

        fun applyUnitLabel() {
            unitBtn.text = "${units[unitIndex]} ▾"
        }

        applyAmountLabel()
        amountBtn.apply {
            textSize = 15f
            gravity = Gravity.CENTER
            minimumWidth = dp(72)
            setTextColor(Color.parseColor("#FFEAF6FF"))
            setBackgroundResource(R.drawable.glass_chip)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener {
                val options = amountOptionsFor(unitIndex)
                val items = options.map { 0xFF00FFFF.toInt() to it.toString() }
                showPickPopup(
                    anchor = this,
                    items = items,
                    checked = (amount - 1).coerceIn(0, options.lastIndex),
                    onPick = { picked ->
                        amount = options[picked]
                        applyAmountLabel()
                        refreshPreview()
                    },
                    directInputMax = amountMaxFor(unitIndex),
                    onDirectInput = { n ->
                        amount = n
                        applyAmountLabel()
                        refreshPreview()
                    }
                )
            }
        }
        applyUnitLabel()
        unitBtn.apply {
            textSize = 15f
            gravity = Gravity.CENTER
            minimumWidth = dp(78)
            setTextColor(Color.parseColor("#FFEAF6FF"))
            setBackgroundResource(R.drawable.glass_chip)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener {
                val items = units.mapIndexed { i, u -> 0xFF00FFFF.toInt() to u }
                showPickPopup(this, items, unitIndex) { picked ->
                    unitIndex = picked
                    // 换单位后把数字收敛到新范围（例如 5 分钟切到「月」仍然是 5 月）；
                    // 原来的数字超出新范围时取新范围最大值，避免出现「99 月」这种挑不到的值。
                    amount = amount.coerceIn(1, amountMaxFor(unitIndex))
                    applyAmountLabel()
                    applyUnitLabel()
                    refreshPreview()
                }
            }
        }
        previewTv.apply {
            textSize = 14f
            setLineSpacing(2f, 1.25f)
            setShadowLayer(2f, 0f, 1f, Color.parseColor("#CC000000"))
            setPadding(dp(4), dp(10), dp(4), dp(2))
        }

        val handler = Handler(Looper.getMainLooper())
        val previewTick = object : Runnable {
            override fun run() {
                if (timerDialogRef?.isShowing == true) {
                    refreshPreview()
                    handler.postDelayed(this, 1000L)
                }
            }
        }

        timerDialogRef = UpdateManager.showStyledDialog(
            activity = this,
            title = "添加计时器",
            positiveText = "确定",
            negativeText = "取消",
            onPositive = {
                val value = amountValue()
                if (value <= 0) {
                    Toast.makeText(this, "请先选择一个计时时长", Toast.LENGTH_SHORT).show()
                    return@showStyledDialog
                }
                val now = System.currentTimeMillis()
                val target = targetOf(value, now)
                val durationLabel = "$value${units[unitIndex]}"
                val endText = fmt.format(java.util.Date(target))
                var title = "计时器 · $durationLabel"
                var seq = 2
                while (data.any { it.title == title }) {
                    title = "计时器 · $durationLabel ($seq)"
                    seq++
                }
                val timer = Countdown(
                    title = title,
                    targetTime = target,
                    displayMode = CountdownFormatter.MODE_STANDARD,
                    remark = "将于 $endText 结束（$durationLabel 后）",
                    isVisible = true,
                    soundEnabled = true,
                    timerDurationMillis = target - now
                )
                data.add(0, timer)
                CountdownStore.save(this, data)
                rebuildList()
                syncService(true)
                Toast.makeText(this, "计时器已开始：$durationLabel，到 $endText 结束", Toast.LENGTH_SHORT)
                    .show()
            }
        ) { host ->
            host.addView(TextView(this).apply {
                text = "计时时长"
                setTextColor(Color.parseColor("#00FFFF"))
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(2))
                addView(amountBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(unitBtn, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(8) })
            }
            host.addView(row)
            host.addView(previewTv)
            refreshPreview()
        }
        timerDialogRef?.setOnDismissListener {
            dismissPickPopup()
            handler.removeCallbacks(previewTick)
        }
        handler.postDelayed(previewTick, 1000L)
    }

    /**
     * 弹出「恢复内置倒计时」对话框（点加号菜单里的「恢复内置」）。
     *
     * 注意：这里不能用原生 AlertDialog 的 setMessage(...) + setMultiChoiceItems(...) ——
     * 系统实现里两者互斥：只要设了说明文字，选项列表就不会被加进视图，
     * 对话框里于是只剩一段话、一个可勾选项都没有（v1.0.0.13 / 14 就是这个毛病）。
     * 因此改成自定义内容：说明文字 + 自带勾选框的选项行，默认全部勾选，
     * 另有「全选 / 全不选」，想恢复哪几个就勾哪几个，最后点确定生效。
     */
    private fun showRestoreBuiltInDialog() {
        val missing = missingBuiltIns()
        if (missing.isEmpty()) {
            // v124 / v272：只有真拖过自定义排序才摆复位入口；没拖过时列表本来就是默认顺序，
            // 这时候弹一个「都在 + 一颗回默认」的对话框，点了多半是白点。
            if (!customOrderUsed()) {
                Toast.makeText(
                    this,
                    "小内置现在排的就是出厂顺序，不用复位",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("小内置都在")
                .setMessage("内置倒计时都乖乖在列表里啦。\n想让它们回到出厂顺序就点「主界面默认排序」。")
                .setPositiveButton("主界面默认排序") { _, _ -> restoreDefaultOrder() }
                .setNegativeButton("先留着", null)
                .show()
            return
        }
        val checked = BooleanArray(missing.size) { true }
        val boxes = ArrayList<CheckBox>()

        UpdateManager.showStyledDialog(
            activity = this,
            title = "把小内置倒计时找回来",
            positiveText = "好呀，找回",
            negativeText = "先留着",
            onPositive = {
                val picked = missing.filterIndexed { i, _ -> checked[i] }
                if (picked.isEmpty()) {
                    Toast.makeText(this, "还没勾选任何小内置倒计时呢", Toast.LENGTH_SHORT).show()
                } else {
                    val restored = picked.count { loadBuiltInBackup(it.type, it.id) != null }
                    restoreBuiltIn(picked)
                    val msg = if (restored > 0)
                        "已经把 ${picked.size} 个小内置倒计时找回来啦（其中 $restored 个还原了原来的设置）"
                    else
                        "已经把 ${picked.size} 个小内置倒计时找回来啦"
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        ) { host ->
            host.addView(TextView(this).apply {
                text = "勾选想找回的倒计时，确定后按删掉之前的设置（主题、模式、动画、提示音这些）还原哦。"
                setTextColor(Color.parseColor("#FFE4EEFF"))
                textSize = 13f
                setLineSpacing(0f, 1.3f)
                setShadowLayer(2f, 0f, 1f, Color.parseColor("#CC000000"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT)
            })

            // 「全选 / 全不选」快捷操作
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(8), 0, dp(2))
            }
            bar.addView(selectAllBtn("全选上") { boxes.forEach { it.isChecked = true } })
            bar.addView(selectAllBtn("全不选啦") { boxes.forEach { it.isChecked = false } })
            // v1.0.0.123（versionCode 272）：只有「用户拖过自定义排序」且「确有内置倒计时被删」
            // 才在找回框里显示「主界面默认排序」；没拖过就隐藏，完成默认排序后按钮当场消失。
            if (customOrderUsed() && missing.isNotEmpty()) {
                val defaultOrderBtn = selectAllBtn("主界面默认排序") {}
                bar.addView(defaultOrderBtn)
                // 完成默认排序后，当前找回框里的这颗按钮立即消失，不必关掉重开
                defaultOrderBtn.setOnClickListener {
                    restoreDefaultOrder()
                    defaultOrderBtn.visibility = View.GONE
                }
            }
            host.addView(bar)

            if (missing.isEmpty()) {
                host.addView(TextView(this).apply {
                    text = "内置倒计时都乖乖在列表里啦"
                    setTextColor(Color.parseColor("#FFC6D5EF"))
                    textSize = 13f
                    setLineSpacing(0f, 1.25f)
                    setShadowLayer(2f, 0f, 1f, Color.parseColor("#CC000000"))
                    setPadding(dp(4), dp(2), dp(4), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                })
            }
            for ((i, def) in missing.withIndex()) {
                val cb = CheckBox(this).apply {
                    isChecked = true
                    minWidth = 0
                    minimumWidth = 0
                    includeFontPadding = false
                    buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#00FFFF"))
                    setOnCheckedChangeListener { _, b -> checked[i] = b }
                }
                boxes.add(cb)
                val texts = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), 0, 0, 0)
                }
                texts.addView(TextView(this).apply {
                    text = def.title
                    setTextColor(Color.parseColor("#FFFFFFFF"))
                    textSize = 15f
                    setLineSpacing(0f, 1.15f)
                    setShadowLayer(2f, 0f, 1f, Color.parseColor("#CC000000"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                texts.addView(TextView(this).apply {
                    text = def.subtitle
                    setTextColor(Color.parseColor("#FFC6D5EF"))
                    textSize = 12.5f
                    setLineSpacing(0f, 1.15f)
                    setShadowLayer(2f, 0f, 1f, Color.parseColor("#CC000000"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT)
                    isClickable = true
                    addView(cb)
                    addView(texts, LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    setOnClickListener { cb.isChecked = !cb.isChecked }
                }
                host.addView(row)
            }
        }
    }

    /** 对话框里的「全选 / 全不选」文字按钮。 */
    private fun selectAllBtn(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#FF4DFBFF"))
            textSize = 13f
            setShadowLayer(2f, 0f, 1f, Color.parseColor("#CC000000"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { onClick() }
        }

    // v197：目标时间统一走 TargetTimeText.full()，日期时间 + 星期几一处算好，列表 / 悬浮窗 / 编辑页共用。

    // ---------------- 内置倒计时的默认排序 / 自定义排序 ----------------

    /** 用户拖出来的内置顺序（逗号串，空表示没拖过、走出厂顺序）。 */
    private fun customBuiltInOrder(): List<Int> =
        orderPrefs.getString("builtin_order", null)
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?: emptyList()

    /**
     * v1.0.0.123（versionCode 272）：用户是否亲手拖拽过自定义排序。
     * 单独落一个布尔标记，不再靠「自定义顺序串 != 出厂清单」推断 ——
     * 后者在版本升级增删内置档、或删除内置项后极易误判，导致按钮该显示时不显示、
     * 不该显示时又冒出来。点「主界面默认排序」时一并清掉。
     */
    private fun customOrderUsed(): Boolean {
        if (orderPrefs.contains("custom_order_used")) {
            return orderPrefs.getBoolean("custom_order_used", false)
        }
        // 老设备升级到 v272 前没写过新标记：回退按旧的自定义顺序串 + 当前相对顺序推断一次，
        // 之后只要拖过或点过「主界面默认排序」就一律以新标记为准。
        val custom = customBuiltInOrder()
        return custom.isNotEmpty() && !isDefaultBuiltInOrder()
    }

    /**
     * v1.0.0.123（versionCode 274/275）：主界面「主界面默认排序」按钮显隐。
     * 只有拖过内置倒计时、使内置顺序偏离主界面默认排序时才显示；
     * 点按钮恢复默认排序（或拖回默认顺序、未拖过内置）后立即隐藏。
     */
    private fun refreshDefaultOrderBtn() {
        if (!::defaultOrderBtn.isInitialized) return
        defaultOrderBtn.visibility =
            if (customOrderUsed() && !isDefaultBuiltInOrder()) View.VISIBLE else View.GONE
    }

    /** 把「当前列表里内置项的前后顺序」记成自定义排序（拖完内置项时调用）。 */
    private fun saveCustomBuiltInOrder() {
        val types = data.mapNotNull { c -> if (c.isBuiltIn()) c.builtIn else null }
        orderPrefs.edit().putString("builtin_order", types.joinToString(",")).apply()
    }

    /**
     * v1.0.0.123（versionCode 275）：当前界面上的内置项是否按「主界面默认排序」排好。
     * 按默认顺序给每个内置档位排名，只要现有内置项的前后顺序单调不减即视为默认排序——
     * 允许删除过内置项（缺项不算乱序）、也允许同档多条新建内置；
     * 任意把后置内置拖到前置之前都会判为自定义排序，拖回即恢复默认。
     */
    private fun isDefaultBuiltInOrder(): Boolean {
        val rank = HashMap<Int, Int>()
        mergedBuiltInOrder(emptyList()).forEachIndexed { i, t ->
            if (!rank.containsKey(t)) rank[t] = i
        }
        var prev = -1
        for (c in data) {
            if (!c.isBuiltIn()) continue
            val r = rank[c.builtIn] ?: return false
            if (r < prev) return false
            prev = r
        }
        return true
    }

    /**
     * v1.0.0.108 / v267：把 24 档节气按「此刻之后最近一次交节时刻」重新排序，
     * 只动节气之间的先后，除夕 / 春节、今年等其它内置项位置一律不碰。
     * 于是「今年倒计时」后面紧跟的就是当前年月日之后最近的那一个节气；
     * 某档归零跳到下一年后，它的目标变成最远的那一档，自然排到 24 档末尾。
     */
    private fun sortedJieqiTypes(): List<Int> =
        (BuiltIn.JIEQI_2027_FIRST..BuiltIn.JIEQI_2027_LAST).toList().sortedBy { t ->
            BuiltIn.fixedTargetMillis(t) ?: Long.MAX_VALUE
        }

    /** 目标顺序：拖出来的（自定义）排前面，出厂顺序把剩下的补齐。 */
    private fun mergedBuiltInOrder(custom: List<Int> = customBuiltInOrder()): List<Int> {
        val m = ArrayList<Int>()
        for (t in custom) if (t in defaultBuiltInOrder && t !in m) m.add(t)
        for (t in defaultBuiltInOrder) if (t !in m) m.add(t)
        // v1.0.0.65：GTA6 / 双11 已下线，出厂顺序改为「当月 → 11/22 零点 → 11/22 下午1点半 → 双12 → 今年」。
        // 老设备存过自定义排序、还没轮到这些档时，别让上面那句「补齐」把它们甩到队尾 ——
        // 按出厂位置插回「当月」后面。用户一旦拖过，它们就进了 custom，这里不再插手。
        if (custom.isNotEmpty() && m.indexOf(BuiltIn.MONTH) >= 0) {
            val wantAfterMonth = listOf(
                BuiltIn.NOV22, BuiltIn.NOV22_1330, BuiltIn.DOUBLE_12, BuiltIn.YEAR
            )
            val move = wantAfterMonth.filter { it !in custom && it in m }
            if (move.isNotEmpty()) {
                for (t in move) m.remove(t)
                var at = m.indexOf(BuiltIn.MONTH) + 1
                for (t in move) {
                    m.add(at, t)
                    at++
                }
            }
        }
        // v1.0.0.70（210）：存过自定义排序的老设备，除夕 / 春节 + 48 节气会被「补齐」甩到队尾；
        // 把它们按出厂顺序整体插到「今年倒计时」后面，与新装 / 升级看到的顺序一致。
        if (custom.isNotEmpty()) {
            val tail = m.filter {
                BuiltIn.isJieqi(it) || BuiltIn.isLunarNewYear(it) || BuiltIn.isNewYearDay(it)
            }
                // v1.0.0.70 / v265：元旦 / 除夕 / 春节初一必须紧跟「今年」、排在小寒前，不受老设备自定义排序影响
                .sortedBy { defaultBuiltInOrder.indexOf(it) }
            val yearAt = m.indexOf(BuiltIn.YEAR)
            if (tail.isNotEmpty() && yearAt >= 0 && tail.first() != m.getOrNull(yearAt + 1)) {
                m.removeAll(tail)
                var at = m.indexOf(BuiltIn.YEAR) + 1
                for (t in tail) { m.add(at, t); at++ }
            }
        }
        // v1.0.0.108 / v267：24 档节气整体按「此刻之后最近一次交节时刻」动态排序 ——
        // 紧跟今年 / 除夕 / 春节之后的就是当前年月日之后最近的那一个节气；
        // 某档归零跳到下一年后目标变成最远的那档，自动挪到 24 档末尾。
        // 只占住原先那些节气槽位，其它内置项（含用户拖出来的顺序）位置一律不动。
        val slots = ArrayList<Int>()
        for (i in m.indices) if (BuiltIn.isJieqi(m[i])) slots.add(i)
        val sorted = sortedJieqiTypes()
        if (slots.size == sorted.size) {
            for (k in slots.indices) m[slots[k]] = sorted[k]
        }
        return m
    }

    /**
     * 把列表里的内置项按「自定义排序（没拖过就是出厂顺序）」排好。
     *
     * 只动内置项之间的先后，普通倒计时的位置一个都不挪：先记住内置项原来占的下标，
     * 把它们整段抠出来，再按同样下标插回去 —— 于是非内置项始终待在原位。
     * 顺序本来就对时直接返回（不做任何事），避免每次刷新都白白重排列表。
     */
    private fun applyBuiltInOrder() {
        val built = data.filter { it.isBuiltIn() }
        if (built.size < 2) return
        val want = ArrayList<Countdown>()
        for (t in mergedBuiltInOrder()) {
            val c = built.firstOrNull { it.builtIn == t }
            if (c != null && c !in want) want.add(c)
        }
        for (c in built) if (c !in want) want.add(c)
        if (want == built) return
        val slots = ArrayList<Int>()
        for (i in data.indices) if (data[i].isBuiltIn()) slots.add(i)
        val out = ArrayList<Countdown>(data)
        for (i in slots.reversed()) out.removeAt(i)
        for (k in slots.indices) out.add(slots[k], want[k])
        data.clear()
        data.addAll(out)
    }

    /** 推倒自定义排序、回到出厂顺序（见 defaultBuiltInOrder）。 */
    private fun restoreDefaultOrder() {
        orderPrefs.edit().remove("builtin_order").putBoolean("custom_order_used", false).apply()
        applyBuiltInOrder()
        CountdownStore.save(this, data)
        rebuildList()
        refreshDefaultOrderBtn()
        syncService()
        // 回显真实结果：点了没变化就别让用户以为这颗按钮坏了
        val nowTypes = data.mapNotNull { if (it.isBuiltIn()) it.builtIn else null }
        val names = nowTypes.joinToString(" → ") { t -> builtInInfo[t]?.first ?: "$t" }
        // v1.0.0.108：节气段是按当前日期动态排的，出厂判断也要比「动态后的目标顺序」
        val isDefault = nowTypes == mergedBuiltInOrder()
        Toast.makeText(
            this,
            if (isDefault)
                "小内置已经回到出厂顺序（每分钟开头，今年后接元旦 / 除夕 / 春节，再接节气）"
            else
                "小内置现在是：\n$names",
            Toast.LENGTH_LONG
        ).show()
    }

    // ---------------- 长按多选删除 ----------------

    /** 长按（按住不动）进入多选：这一条先勾上，顶部横幅亮出来，每行都露出勾选框。 */
    fun enterMultiSelect(c: Countdown) {
        if (dragInfo != null) return
        // 兜底：这条已经被收掉了（比如批量删完、或数据刚被别处换过）就别再勾它
        if (!data.any { it.id == c.id }) return
        multiSelectOn = true
        selectedIds.clear()
        selectedIds.add(c.id)
        showSelectBar()
        rebuildList()
    }

    /** 退出多选（点「取消」/ 勾空了 / 删完）。 */
    fun exitMultiSelect() {
        if (!multiSelectOn) return
        multiSelectOn = false
        selectedIds.clear()
        hideSelectBar()
        rebuildList()
    }

    /** v126：横幅上的「全选」——一次把当前列表里所有倒计时都勾上（查找时只勾匹配到的）。 */
    private fun selectAllRows() {
        selectedIds.addAll(visibleCountdowns().map { it.id })
        updateSelectBar()
        rebuildList()
    }

    /** v126：横幅上的「全不选」——全部取消勾，空手退出多选。 */
    private fun clearAllRows() {
        if (selectedIds.isEmpty()) return
        selectedIds.clear()
        exitMultiSelect()
    }

    /** 多选模式下点一下这一行 = 勾上 / 取消勾上。 */
    fun toggleSelect(c: Countdown) {
        if (!selectedIds.add(c.id)) selectedIds.remove(c.id)
        updateSelectBar()
        rebuildList()
        if (selectedIds.isEmpty()) exitMultiSelect()
    }

    private fun showSelectBar() {
        selBar.visibility = View.VISIBLE
        // v126：只有一条的时候「全选 / 全不选」没什么可切的，收起来免得点了个寂寞
        val multi = data.size > 1
        findViewById<View>(R.id.selAllBtn).visibility = if (multi) View.VISIBLE else View.GONE
        findViewById<View>(R.id.selNoneBtn).visibility = if (multi) View.VISIBLE else View.GONE
        updateSelectBar()
    }

    private fun hideSelectBar() {
        selBar.visibility = View.GONE
    }

    /** 当前列表里所有倒计时 id 的集合（回调里判断「这一条还在不在」用，避免每次都遍历）。 */
    private fun hasIds(): Set<String> = data.map { it.id }.toSet()

    /** 横幅上的「已选 N 个」。 */
    private fun updateSelectBar() {
        selCountTv.text = "已经挑了 ${selectedIds.size} 个"
    }

    /** 把勾着的都收起来（内置项照样存快照，「找回小内置」能原样捞回来）。 */
    private fun deleteSelected() {
        val picked = data.filter { it.id in selectedIds }
        if (picked.isEmpty()) {
            exitMultiSelect()
            return
        }
        val builtInCount = picked.count { it.isBuiltIn() }
        val what = if (picked.size == 1) "「${picked[0].title}」" else "挑好的这 ${picked.size} 个"
        val tip = if (builtInCount > 0)
            "\n（里面有 $builtInCount 个是内置倒计时，会一并存成快照，「找回小内置」还能原样捞回来）"
        else ""
        AlertDialog.Builder(this)
            .setTitle("要收起选中的吗")
            .setMessage("要把 $what 都收起来吗？它们会舍不得你呢～$tip")
            .setPositiveButton("好呀，收起") { _, _ -> removeSelected() }
            .setNegativeButton("先留着", null)
            .show()
    }

    /** 执行批量删除：内置项走「收起」流程（存快照 + 记不再自动补齐），普通项直接划掉。 */
    private fun removeSelected() {
        // ⚠️ 必须遍历「快照」：下面要一边删一边改 data，直接 for (c in data) 会抛
        // ConcurrentModificationException（批量删两条以上必闪退）
        val picked = data.filter { it.id in selectedIds }
        if (picked.isEmpty()) {
            exitMultiSelect()
            return
        }
        try {
            for (c in picked) {
                if (c.isBuiltIn()) removeBuiltInEntryQuiet(c) else removeEntryQuiet(c)
            }
        } catch (e: Throwable) {
            android.util.Log.w("MainActivity", "removeSelected: ${e.message}")
        }
        selectedIds.clear()
        multiSelectOn = false
        hideSelectBar()
        CountdownStore.save(this, data)
        rebuildList()
        syncService()
    }


    // ---------------- 单条倒计时行（含滑动/拖动手势） ----------------

    inner class CountdownRow(context: Context) : FrameLayout(context) {

        lateinit var front: LinearLayout
        lateinit var actions: LinearLayout
        lateinit var titleTv: TextView
        lateinit var subTv: TextView
        lateinit var timeHead: TextView   // 最后一位数字之前的文本（动画时不参与）
        lateinit var timeLast: TextView   // 最后一位数字 —— 跳秒动画只作用在它身上
        lateinit var timeTail: TextView   // 最后一位数字之后的单位字样（如「秒」）
        lateinit var remarkTv: TextView
        lateinit var pickupStateTv: TextView // v201：仅 11/22 零点档显示的周期提醒状态行
        lateinit var showBtn: Button
        lateinit var modeBtn: Button
        lateinit var animBtn: Button
        lateinit var colorBtn: Button
        lateinit var editBtn: Button
        lateinit var deleteBtn: Button
        lateinit var videoBtn: Button   // v1.0.0.85：计时器专属的「视频」按钮（动画 / 颜色按钮旁）
        lateinit var netBtn: Button     // v1.0.0.88：视频按钮旁的「联网」更新素材按钮
        lateinit var updateTv: TextView // v1.0.0.88：更新进度行，点它切百分比
        var updatePercent = false
        // v1.0.0.102：当前阶段状态（连接中 / 校验中 / 替换中…），始终显示在这行进度前面
        var updateStatusText = ""
        private var lastDone = 0L
        private var lastTotal = 0L
        private var lastIndex = 0
        private var lastCount = 0
        lateinit var soundLabelBtn: Button // 按钮行上的「提示音名称」（只有自定义倒计时才亮）
        lateinit var pauseBtn: Button      // v177：华都云境悦府购买正计时的「暂停 / 开始」按钮
        lateinit var checkBox: CheckBox // 多选删除用的勾选框（平时藏着）
        var boundId: String = ""
        private var bound: Countdown? = null
        /** 上一次显示的时间文本：只有文本真的变了才播放动画（天/周等模式并非每秒都变）。 */
        private var lastTimeText = ""
        private var actionsWidth = 0
        private var downX = 0f
        private var downY = 0f
        private var downRawY = 0f
        private var startTx = 0f
        private var mode = 0 // 0 无 / 1 横向滑动 / 2 纵向滚动 / 3 拖动
        /** 这一行当前是否还挂在窗口上（rebuildList 会把旧行摘掉，摘掉后不能再回调它）。 */
        private var attached = false
        private val LONG_PRESS = 300L
        /** 长按已到时：接下来按住不动 = 进多选，接着往上下滑 = 拖动排序。 */
        private var pressArmed = false
        /** 最近一次触摸点（判断「原地抬手」还是「手指挪开了」用，见 ACTION_UP 分支）。 */
        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private val SLOP = 12

        private val longPress = Runnable {
            if (mode == 0 && bound != null) {
                // v121 定型：长按满 350ms 只做「预备」，不再自动跳进多选。
                // 预备之后两种走向二选一 ——
                //   手指接着往上下滑 = 拖排序（见 ACTION_MOVE 分支）
                //   手指原地抬手      = 进多选删除（见 ACTION_UP 分支）
                // ⚠️ 旧写法是「到账后再挂 420ms 宽限期，期内不动就进多选」，手慢一点必然被
                //    「进多选」抢走，想拖排序的用户看着就是"自定义排序点了没反应"（v118~v120 连报三次）。
                pressArmed = true
                // v122：长按到点的瞬间就告诉外层「别再抢这串手势」——
                // 外层 ScrollView 只要看到纵向漂移超过 slop 就会收走事件，
                // 手指还没拖起来整串就 CANCEL 了（这就是「拖不动」的第二个原因）
                (parent as? ViewGroup)?.requestDisallowInterceptTouchEvent(true)
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            }
        }

        fun bind(c: Countdown) {
            removeAllViews()
            val v = LayoutInflater.from(context).inflate(R.layout.item_countdown, this, false)
            addView(v)

            front = v.findViewById(R.id.itemFront)
            actions = v.findViewById(R.id.itemActions)
            titleTv = v.findViewById(R.id.itemTitle)
            subTv = v.findViewById(R.id.itemSub)
            timeHead = v.findViewById(R.id.itemTimeHead)
            timeLast = v.findViewById(R.id.itemTimeLast)
            timeTail = v.findViewById(R.id.itemTimeTail)
            remarkTv = v.findViewById(R.id.itemRemark)
            pickupStateTv = v.findViewById(R.id.itemPickupState)
            showBtn = v.findViewById(R.id.itemShow)
            modeBtn = v.findViewById(R.id.itemMode)
            animBtn = v.findViewById(R.id.itemAnim)
            colorBtn = v.findViewById(R.id.itemColor)
            soundLabelBtn = v.findViewById(R.id.itemSoundLabel)
            pauseBtn = v.findViewById(R.id.itemPause)
            editBtn = v.findViewById(R.id.itemEdit)
            deleteBtn = v.findViewById(R.id.itemDelete)
            videoBtn = v.findViewById(R.id.itemVideo)
            netBtn = v.findViewById(R.id.itemNet)
            updateTv = v.findViewById(R.id.itemVideoUpdate)

            bound = c
            boundId = c.id

            // 只剩一种显示模式的条目（例如每分钟，标准模式就是秒模式）不摆切换按钮，
            // 免得留一颗点下去什么也不动的按钮占地方
            modeBtn.visibility =
                if (CountdownFormatter.hasModeSwitch(c.builtIn)) View.VISIBLE else View.GONE
            // v173：这颗按钮动态显示当前选中的显示模式名（标准模式 / 毫秒模式 / 天时分秒 …），
            // 跟悬浮窗顶部那行一个写法；点它依旧弹出下拉框挑模式
            if (modeBtn.visibility == View.VISIBLE) {
                modeBtn.text = CountdownFormatter.modeName(c.displayMode, c.builtIn)
            }
            // v1.0.0.85：只有计时器（timerDurationMillis>0）才给「视频」按钮，
            // 它和动画 / 颜色并排，风格与其他玻璃 chip 按钮一致；普通 / 内置倒计时不显示。
            val isTimer = c.timerDurationMillis > 0L
            if (isTimer) {
                // v1.0.0.90：计时器比普通倒计时多两颗按钮，chip 改紧凑排布，
                // 整排仍落在卡片宽度内（高度也用 minHeight 对齐），卡片尺寸与普通倒计时一致。
                val cd = resources.displayMetrics.density
                val pad = (4 * cd).toInt()
                for (chip in listOf(
                    showBtn, modeBtn, animBtn, videoBtn, netBtn, colorBtn, soundLabelBtn
                )) {
                    chip.textSize = 11f
                    chip.setPadding(pad, pad, pad, pad)
                    chip.minHeight = (28 * cd).toInt()
                    val lp = chip.layoutParams as? LinearLayout.LayoutParams
                    if (lp != null) {
                        lp.marginStart = (3 * cd).toInt()
                        chip.layoutParams = lp
                    }
                }
            }
            videoBtn.visibility = if (isTimer) View.VISIBLE else View.GONE
            netBtn.visibility = if (isTimer) View.VISIBLE else View.GONE
            // v1.0.0.103：先清再按 id 恢复。更新进行中列表一重建，
            // 回调原本写给旧行（已成孤儿 View），新行就永远空白 —— 这是「进度中途消失」的根因。
            updatePercent = false
            updateStatusText = ""
            lastDone = 0L
            lastTotal = 0L
            lastIndex = 0
            lastCount = 0
            updateTv.visibility = View.GONE
            updateTv.setOnClickListener {
                updatePercent = !updatePercent
                renderUpdateProgress()
            }
            if (updatingRowId == c.id && VideoLibraryUpdater.isBusy()) {
                updateStatusText = updatingStatusText
                showUpdateProgress(updatingDone, updatingTotal, updatingIndex, updatingCount)
            }

            // 多选删除的勾选框：平时藏着，进了多选才每行都亮出来
            checkBox = v.findViewById(R.id.itemCheck)
            checkBox.visibility = if (this@MainActivity.multiSelectOn) View.VISIBLE else View.GONE
            checkBox.isChecked = c.id in this@MainActivity.selectedIds
            // v122/v125：勾选框现在浮在卡片最上层（见 item_countdown.xml，抬升 6dp 高过卡片的 4dp），
            // 亮出来时给卡片内容让出右边一条（勾选框 34dp + 外边距 10dp），
            // 否则它会盖在标题文字上面；退出多选再原样收回去
            val d = resources.displayMetrics.density
            val side = (12 * d).toInt()
            val rightPad = if (checkBox.visibility == View.VISIBLE) {
                side + (44 * d).toInt()
            } else {
                side
            }
            front.setPadding(side, side, rightPad, side)

            showBtn.setOnClickListener { bound?.let { this@MainActivity.onShowToggle(it) } }
            // v156：「显示模式 / 动画 / 颜色」三颗都改成点开下拉框挑（传自己当锚点，面板贴着它展开）
            modeBtn.setOnClickListener { bound?.let { this@MainActivity.onModePick(it, modeBtn) } }
            animBtn.setOnClickListener { bound?.let { this@MainActivity.onAnimPick(it, animBtn) } }
            colorBtn.setOnClickListener { bound?.let { this@MainActivity.onColorPick(it, colorBtn) } }
            // 提示音名称按钮：普通倒计时恒亮；内置这一档由它自己那颗「启用自定义提示音」
            // 开关定（soundEditable() 一行就判定完），关着就整颗收起、归零只响默认提示音
            soundLabelBtn.visibility = if (c.soundEditable()) View.VISIBLE else View.GONE
            soundLabelBtn.text = SoundNames.name(context, c.soundUri)
            soundLabelBtn.setOnClickListener { bound?.let { this@MainActivity.onSound(it) } }
            // 把「这一行」一起交给下面两个动作：提示框被取消（或点「先不了」）时，
            // 这一行要自己滑回原位，别一直敞着操作层留在那儿。
            videoBtn.setOnClickListener { bound?.let { this@MainActivity.onVideo(it) } }
            netBtn.setOnClickListener { this@MainActivity.onVideoNetwork(this@CountdownRow) }
            editBtn.setOnClickListener { bound?.let { this@MainActivity.onEdit(it, this@CountdownRow) } }
            deleteBtn.setOnClickListener { bound?.let { this@MainActivity.onDelete(it, this@CountdownRow) } }
            // v177：华都云境悦府购买正计时的「暂停 / 开始」（玻璃质感，与 GTA6 展开悬浮窗同一路数）
            pauseBtn.setOnClickListener { bound?.let { this@MainActivity.onPauseToggle(it) } }

            // 展开（滑开）状态下：点一下前景主内容区、或点一下操作面板空白处，都能收回。
            // 多选模式下这两下都让位给「勾上 / 取消勾上这一条」。
            front.setOnClickListener {
                if (this@MainActivity.multiSelectOn) {
                    bound?.let { this@MainActivity.toggleSelect(it) }
                } else if (isOpen()) {
                    closeIfOpen()
                }
            }
            actions.setOnClickListener { if (isOpen()) closeIfOpen() }

            refreshAll()
            // 未滑动时不绘制操作层（invisible 仍会测量，宽度照常可测），
            // 同时掐掉可能还在跑的滑动动画、把按钮透明度/缩放复位，免得复用视图时带着旧状态
            stopRevealAnim()
            setActionsRevealed(false)
            applyReveal(0f)
            // 布局完成后获取“露出门宽度”（取操作层宽度，右滑即露出编辑/删除按钮）
            post { actionsWidth = actions.measuredWidth }
        }

        /** v1.0.0.88：把联网下载的累计进度写到卡片上（调用方已切到 UI 线程）。 */
        fun showUpdateProgress(done: Long, total: Long, index: Int, count: Int) {
            lastDone = done
            lastTotal = total
            lastIndex = index
            lastCount = count
            if (!::updateTv.isInitialized) return
            updateTv.visibility = View.VISIBLE
            renderUpdateProgress()
        }

        /**
         * v1.0.0.106：进度固定排在最前，始终同时显示「已下载 X / 总大小 Y（百分比）」。
         * 旧版默认只给 X/Y、百分比要点击切换，切换后 X/Y 又没了；再叠加单行 ellipsize=end
         * 被长长的状态文字挤掉，用户就「看不到进度」。现在两种模式都带 X/Y 和百分比，
         * 进度在前、状态在后，配合两行显示，进度数字一定看得见。
         */
        fun renderUpdateProgress() {
            if (!::updateTv.isInitialized) return
            val pct = if (lastTotal > 0L) ((lastDone * 100L) / lastTotal).coerceIn(0L, 100L) else 0L
            val mb = { v: Long -> String.format(Locale.CHINA, "%.1fMB", v / 1048576f) }
            // v1.0.0.107：第一行固定是进度（已下载/总量/百分比），第二行是状态；用换行符
            // 显式分行，不再靠 TextView 自动折行（否则断在「正在下载第」中间很难读）。
            // 不再把「第 i/N 段」塞进进度行 —— 它和状态里的段号分母不同（7/39 配 7/36、9/39），
            // 三个段号并排让用户分不清；段号只在状态行出现一次，且统一成全局 39 段口径。
            val head = if (updatePercent) {
                "更新素材 ${pct}%（${mb(lastDone)} / ${mb(lastTotal)}）"
            } else {
                "已下载 ${mb(lastDone)} / 总 ${mb(lastTotal)}（${pct}%）"
            }
            updateTv.text = if (updateStatusText.isEmpty()) head else "$head\n$updateStatusText"
        }

        private var velX = 0f
        private var lastX = 0f

        /** 当前是否已滑开（露出操作按钮）。 */
        private fun isOpen(): Boolean {
            ensureActionsWidth()
            return front.translationX < -actionsWidth / 2f
        }

        /**
         * 是否绘制底层操作按钮（编辑 / 删除）。
         * 未滑开时整层不绘制，避免它被半透明前景透出来、与倒计时文字重叠。
         */
        fun setActionsRevealed(revealed: Boolean) {
            actions.visibility = if (revealed) View.VISIBLE else View.INVISIBLE
        }

        /**
         * 量「露出门」的宽度。
         *
         * bind() 里是在 post 回调里量操作层的宽度，刚按下手指那一下它可能还是 0
         * ——那样跟手阶段会被整个跳过、松手也会走「直接落位不做动画」的分支，
         * 看着就像「左滑没反应 / 动画没生效」。这里每次用到都先兜底量一次，
         * 量不到就按两颗按钮的宽度估一个，保证手势一开始就正常。
         */
        private fun ensureActionsWidth() {
            if (actionsWidth > 0) return
            val w = actions.measuredWidth
            if (w > 0) {
                actionsWidth = w
                return
            }
            actionsWidth = editBtn.width + deleteBtn.width + dp(24)
            if (actionsWidth < dp(72)) actionsWidth = dp(72) // 至少能露出一颗按钮
        }

        /** 当前滑动露出进度（0 完全收起 / 1 完全展开）。 */
        private fun revealProgress(): Float {
            ensureActionsWidth()
            if (actionsWidth <= 0) return 0f
            return (-front.translationX / actionsWidth).coerceIn(0f, 1f)
        }

        /**
         * 把「露出进度」落到画面上（左滑动画的核心）：
         * 整块操作面板跟着淡入、并从右侧轻轻滑进来；两颗按钮再错开一点出场 ——
         * 编辑稍早、删除稍晚，各自带横向位移 + 从小幅放大回弹到原尺寸，
         * 展开时看着像依次弹出来；收回时按同样的顺序倒着淡回去。
         * 另一半是「倒计时淡出」：左滑时上面那块倒计时整片慢慢淡掉（推到头几乎全透明，
         * 看着像卡片被掀开露出底下两层）；往右滑收回正好反过来 —— 倒计时淡回来、
         * 两颗按钮倒着淡出。前景同时轻微放大一点点，做出「卡片被推开」的层次感。
         */
        private fun applyReveal(p: Float) {
            ensureActionsWidth()
            if (actionsWidth <= 0) return
            val e = p.coerceIn(0f, 1f)
            if (e <= 0f) {
                // 完全收起时把面板属性擦干净，免得下次滑开带着半透明的旧状态
                actions.alpha = 1f
                actions.translationX = 0f
                front.alpha = 1f
                front.scaleX = 1f
                front.scaleY = 1f
                resetButtons()
                return
            }
            actions.alpha = 0.3f + 0.7f * e
            actions.translationX = (1f - e) * dp(40).toFloat()
            val ea = (e * 1.55f).coerceIn(0f, 1f)
            editBtn.alpha = ea
            editBtn.translationX = (1f - ea) * dp(32).toFloat()
            editBtn.translationY = (1f - ea) * (-dp(14)).toFloat()
            editBtn.scaleX = 0.7f + 0.3f * ea
            editBtn.scaleY = 0.7f + 0.3f * ea
            val da = ((e - 0.32f) * 1.55f).coerceIn(0f, 1f)
            deleteBtn.alpha = da
            deleteBtn.translationX = (1f - da) * dp(32).toFloat()
            deleteBtn.translationY = (1f - da) * (-dp(14)).toFloat()
            deleteBtn.scaleX = 0.7f + 0.3f * da
            deleteBtn.scaleY = 0.7f + 0.3f * da
            // 左滑：操作层往里淡入的同时，上面那块倒计时整片淡出（推到头几乎全透明）；
            // 往右滑收回时 p 变小，这一行自然反过来 —— 倒计时淡回来、按钮倒着淡出。
            front.alpha = 1f - e
            front.scaleX = 1f + 0.03f * e
            front.scaleY = 1f + 0.03f * e
        }

        /** 把两颗按钮的属性复位到「没滑开」的样子。 */
        private fun resetButtons() {
            editBtn.alpha = 0f
            deleteBtn.alpha = 0f
            editBtn.translationX = 0f
            editBtn.translationY = 0f
            editBtn.scaleX = 1f
            editBtn.scaleY = 1f
            deleteBtn.translationX = 0f
            deleteBtn.translationY = 0f
            deleteBtn.scaleX = 1f
            deleteBtn.scaleY = 1f
        }

        /** 跟手滑动时立刻按当前位移画一遍（手指走多少，按钮就淡入多少）。 */
        private fun syncRevealFromDrag() {
            ensureActionsWidth()
            if (actionsWidth <= 0) return
            if (front.translationX < -1f) setActionsRevealed(true)
            applyReveal(revealProgress())
        }

        /** 当前正在跑的滑动动画（用户重新上手 / 开始拖排序时要掐掉它）。 */
        private var revealAnim: ValueAnimator? = null

        /**
         * 掐掉正在跑的滑动动画，保持画面停在当前进度。
         *
         * 先摘掉引用再 cancel：cancel() 会顺带触发 onAnimationEnd，
         * 那里靠「引用是否还是自己」判断是不是自己那份收尾 —— 先置空就不会
         * 把上一轮动画的终态（比如收起时的归零）盖到刚恢复跟手的手指上。
         */
        private fun stopRevealAnim() {
            val a = revealAnim
            revealAnim = null
            a?.cancel()
        }

        /**
         * 滑到指定 translationX：左滑展开（target 为负）与右滑收回（target = 0）都走这里。
         * 用 ValueAnimator 一条动画同时驱动「前景位移」和「按钮淡入淡出」，两者永远同步。
         */
        private fun animateTo(target: Float) {
            ensureActionsWidth()
            val open = target < -1f
            stopRevealAnim()
            if (open) setActionsRevealed(true)
            if (actionsWidth <= 0) { // 实在量不到宽度：直接落位，不做动画
                front.translationX = target
                applyReveal(if (open) 1f else 0f)
                if (!open) setActionsRevealed(false)
                return
            }
            val from = revealProgress()
            val anim = ValueAnimator.ofFloat(from, if (open) 1f else 0f)
            anim.addUpdateListener { va ->
                val p = va.animatedValue as Float
                front.translationX = target * p
                applyReveal(p)
            }
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (revealAnim !== animation) return
                    revealAnim = null
                    if (open) {
                        front.translationX = target
                        applyReveal(1f)
                    } else {
                        front.translationX = 0f
                        applyReveal(0f)
                        setActionsRevealed(false)
                    }
                }
            })
            anim.duration = if (open) 280L else 240L
            // 展开来一下小回弹（橡皮筋感），收回则稳稳减速就位，不向右过冲
            anim.interpolator = if (open) OvershootInterpolator(1.4f) else DecelerateInterpolator(1.6f)
            revealAnim = anim
            anim.start()
        }

        /** 若已滑开则收起（右滑动画走的是上面同一套）。 */
        fun closeIfOpen() {
            if (isOpen()) animateTo(0f)
        }

        /** 全量刷新（模式/显隐变化后）。 */
        fun refreshAll(now: Long = AlignedClock.now()) {
            val c = bound ?: return
            c.refreshBuiltInTarget() // 内置项先对齐目标时间，保证「目标:」行显示的是当前周期
            titleTv.text = c.title
            // v115：名称文字用提亮色（柔色在深色玻璃卡上偏暗、看不清），倒计时数字仍用柔色
            titleTv.setTextColor(ThemeColors.titleColorOf(c.customColorArgb))
            subTv.text = "目标： " + TargetTimeText.full(c.targetTime) +
                    " | " + CountdownFormatter.modeName(c.displayMode, c.builtIn)
            lastTimeText = c.remainingText(now)
            applyTimeText(lastTimeText, c.customColorArgb)
            // 整表重建不播动画（否则一进界面所有条目一起乱动），但要确保属性干净
            AnimStyle.stop(timeLast)
            AnimStyle.reset(timeLast, c.customColorArgb)
            // 备注：内置项用随目标时间同步变化的实时备注（跨整点 / 跨天立刻跟着变）
            refreshRemark()
            refreshPickupState()
            showBtn.text = if (c.isVisible) "收起悬浮窗" else "展开悬浮窗"
            // 动画效果名称显示在「显示 / 显示模式」按钮之后
            animBtn.text = AnimStyle.name(c.animStyle)
            // 「颜色」按钮上挂着当前色名（青色 / 品红 …），挑完当场就能看见换了色
            colorBtn.text = ThemeColors.nameOf(c.customColorArgb)
            // v173：模式按钮同步显示当前模式名（切模式 / 换内置项后这一颗也要跟着变）
            if (modeBtn.visibility == View.VISIBLE) {
                modeBtn.text = CountdownFormatter.modeName(c.displayMode, c.builtIn)
            }
            // v177：华都云境悦府购买正计时的「暂停 / 开始」按钮（玻璃质感，与 GTA6 展开悬浮窗同一路数）
            if (c.builtIn == BuiltIn.HUADU_BUY) {
                pauseBtn.visibility = View.VISIBLE
                pauseBtn.text = if (c.paused) "开始" else "暂停"
            } else {
                pauseBtn.visibility = View.GONE
            }
        }

        /** v201：仅 11/22 零点档动态显示「每 X 提醒一次」的开关 / 间隔 / 下次提醒时间。 */
        private fun refreshPickupState() {
            val c = bound ?: return
            val tv = pickupStateTv
            if (c.builtIn != BuiltIn.NOV22) {
                if (tv.visibility != View.GONE) tv.visibility = View.GONE
                return
            }
            val s = try {
                PickupReminder.statusText(context)
            } catch (t: Throwable) {
                "周期提醒：状态读取中"
            }
            if (tv.text.toString() != s) tv.text = s
            if (tv.visibility != View.VISIBLE) tv.visibility = View.VISIBLE
        }

        /** 刷新备注行：内置项显示随目标时间同步变化的实时备注，其它项沿用原备注。 */
        fun refreshRemark() {
            val c = bound ?: return
            showRemark(c.remarkText(TimeFormatPref.is24Hour(context)))
        }

        /** 按备注文本显示 / 隐藏备注行；文本没变就不重设，避免每秒无谓改写视图。 */
        private fun showRemark(text: String) {
            if (text.isBlank()) {
                if (remarkTv.visibility != View.GONE) remarkTv.visibility = View.GONE
                return
            }
            val full = "备注： " + text.replace("\n", " ")
            val tv = remarkTv
            if (tv.text.toString() != full) tv.text = full
            if (tv.visibility != View.VISIBLE) tv.visibility = View.VISIBLE
        }

        /** 仅刷新时间文本（不重建视图，保留滑动/拖动状态）；now 由调用方统一给定。 */
        fun refreshTime(now: Long = AlignedClock.now()) {
            val c = bound ?: return
            refreshPickupState() // v201：状态行每秒跟着「下次提醒时间」走，开关一改立刻可见
            val text = c.remainingText(now)
            if (text == lastTimeText) return
            lastTimeText = text
            applyTimeText(text, c.customColorArgb)
            AnimStyle.play(timeLast, c.animStyle, c.customColorArgb)
        }

        /**
         * 给拖动浮层用的时间刷新：跟随列表一起走秒，但不播跳秒动画
         *（拖动过程中播放缩放/坠落等动画会让手指下的卡片发抖）。
         */
        fun refreshTimeQuiet(now: Long = AlignedClock.now()) {
            val c = bound ?: return
            val text = c.remainingText(now)
            if (text == lastTimeText) return
            lastTimeText = text
            applyTimeText(text, c.customColorArgb)
        }

        /**
         * v172：毫秒模式高频走秒专用——和 refreshTime 一样只刷时间文本，
         * 但不播跳秒动画（30fps 下播动画只会糊成一团，纯数字快速递减更干净）。
         */
        fun refreshTimeFast(now: Long) {
            val c = bound ?: return
            val text = c.remainingText(now)
            if (text == lastTimeText) return
            lastTimeText = text
            applyTimeText(text, c.customColorArgb)
        }

        /** v172：这条卡片当前是否正以毫秒模式显示（供毫秒副时钟判断要不要高频刷它）。 */
        fun isMillisNow(): Boolean = bound?.let { CountdownFormatter.isMillisMode(it.displayMode, it.builtIn) } ?: false

        /** 把时间文本拆成三段显示。 */
        private fun applyTimeText(text: String, color: Int) {
            val (head, last, tail) = CountdownFormatter.splitLastDigit(text)
            timeHead.text = head
            timeLast.text = last
            timeTail.text = tail
            timeHead.setTextColor(color)
            timeLast.setTextColor(color)
            timeTail.setTextColor(color)
        }

        /**
         * 拖动状态：原位条目隐藏但仍占据布局（visibility = INVISIBLE），
         * 这样列表其它条目不会跳动，也不会出现「原地虚影 + 手指上的卡片」两层并存的观感。
         */
        fun setDragging(on: Boolean) {
            visibility = if (on) View.INVISIBLE else View.VISIBLE
        }

        /** 拖动结束后复位手势状态（复位到静止、未滑动）。 */
        fun resetDragState() {
            mode = 0
            stopRevealAnim()
            front.translationX = 0f
            applyReveal(0f)
            setActionsRevealed(false)
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (bound == null) return false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    downRawY = e.rawY
                    startTx = front.translationX
                    lastX = e.x
                    lastTouchX = e.x
                    lastTouchY = e.y
                    velX = 0f
                    mode = 0
                    pressArmed = false
                    stopRevealAnim() // 重新上手：掐掉未跑完的滑动动画，交回手指控制
                    if (actionsWidth == 0) actionsWidth = actions.measuredWidth
                    removeCallbacks(longPress)
                    postDelayed(longPress, LONG_PRESS)
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (mode == 3) return true
                    lastTouchX = e.x
                    lastTouchY = e.y
                    if (mode == 0) {
                        val dx = e.x - downX
                        val dy = e.y - downY
                        // 长按满 350ms 之后手指接着往上下滑 —— 这时还是「拖动排序」
                        // 长按预备这条只保留「往上下滑 = 拖排序」的走法，
                        // 进多选那一半改由 ACTION_UP 的「原地抬手」负责（见下）。
                        // ⚠️ 阈值必须 <= SLOP(12)：原来写 24f 时，手指刚滑过 12px 就先被下面
                        //    的「纵向滚动」分支（mode=2）抢走并 removeCallbacks(longPress)，
                        //    pressArmed 永远置不上位，beginDrag 一次也走不到 —— 这就是
                        //    「自定义排序点了没反应」的真根因（v118~v120 连报三次）。
                        //    另外这一段必须排在下面的横向/纵向滑动分支之前，否则长按根本没机会生效。
                        if (pressArmed && Math.abs(dy) > SLOP) {
                            pressArmed = false
                            beginDrag(this@CountdownRow, bound!!, downRawY.toInt())
                            // 拖拽成功（已生成幽灵）才进入拖动模式；失败则回退，避免卡在 mode=3
                            mode = if (dragInfo != null) 3 else 0
                            return true
                        }
                        if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > SLOP) {
                            mode = 1
                            removeCallbacks(longPress)
                            return true
                        } else if (Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > SLOP) {
                            mode = 2
                            removeCallbacks(longPress)
                            return false
                        }
                    }
                    return false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPress)
                    if (mode == 3) {
                        this@MainActivity.endDrag()
                        mode = 0
                        pressArmed = false
                        return true
                    }
                    // v121：长按预备中、手指全程没挪出 SLOP、这一行还挂着 —— 原地抬手 = 进多选删除。
                    // attached / hasIds() 两道门必须留着：进多选会整表重建把本行摘下来，
                    // 摘掉之后这个回调还可能再跑一次，不挡就会对着旧行反复重建列表。
                    if (e.action == MotionEvent.ACTION_UP && pressArmed && mode == 0
                        && bound != null && attached && boundId in this@MainActivity.hasIds()) {
                        val movedFar = Math.abs(lastTouchX - downX) > SLOP ||
                                Math.abs(lastTouchY - downY) > SLOP
                        pressArmed = false
                        if (!movedFar) {
                            this@MainActivity.enterMultiSelect(bound!!)
                            return true
                        }
                    }
                    pressArmed = false
                    return false
                }
            }
            return false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (bound == null) return false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    // 不抢占手势：交给 ScrollView 处理纵向滚动；
                    // 横向滑动/长按由 onInterceptTouchEvent 截获后转交到这里。
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (mode == 3) {
                        (parent as? ViewGroup)?.requestDisallowInterceptTouchEvent(true)
                        this@MainActivity.dragMove(e.rawY.toInt())
                        return true
                    }
                    if (mode == 0) {
                        if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > SLOP) {
                            mode = 1
                            (parent as? ViewGroup)?.requestDisallowInterceptTouchEvent(true)
                        } else if (Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > SLOP) {
                            mode = 2
                            return false // 纵向：让 ScrollView 滚动
                        }
                    }
                    if (mode == 1) {
                        (parent as? ViewGroup)?.requestDisallowInterceptTouchEvent(true)
                        velX = e.x - lastX
                        lastX = e.x
                        if (actionsWidth <= 0) ensureActionsWidth()
                        var tx = startTx + dx
                        tx = tx.coerceIn(-actionsWidth.toFloat(), 0f)
                        front.translationX = tx
                        // 左滑跟手动画：手指走多少，下面的编辑/删除就淡入多少
                        syncRevealFromDrag()
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (mode == 3) {
                        this@MainActivity.endDrag()
                        mode = 0
                        (parent as? ViewGroup)?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                    if (mode == 1) {
                        // 回收更宽松：展开后向右回滑约 40% 即收起，也支持快速右滑甩回收；
                        // 收起状态下向左滑过半（或快速左滑）则展开。
                        val wasOpen = startTx < -actionsWidth / 2f
                        val pos = front.translationX
                        val target = if (wasOpen) {
                            // 展开后回滑超过 40%（或快速右甩）即收起，阈值比打开更宽松
                            if (pos > -actionsWidth * 0.6f || velX > 6f) 0f else -actionsWidth.toFloat()
                        } else {
                            if (pos < -actionsWidth * 0.5f || velX < -6f) -actionsWidth.toFloat() else 0f
                        }
                        animateTo(target)
                        mode = 0
                        (parent as? ViewGroup)?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                    mode = 0
                    return false
                }
            }
            return false
        }

        override fun onAttachedToWindow() {
            attached = true
            super.onAttachedToWindow()
        }

        override fun onDetachedFromWindow() {
            attached = false
            // 长按回调也要掐：它会在条目已经被 rebuildList() 摘掉之后还跑一遍，对着旧行重建列表
            removeCallbacks(longPress)
            pressArmed = false
            super.onDetachedFromWindow()
        }
    }
}
