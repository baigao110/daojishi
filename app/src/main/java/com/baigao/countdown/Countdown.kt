package com.baigao.countdown

import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

/**
 * v1.0.0.123（versionCode 260）：内置倒计时「目标时间动态备注」。
 * 与普通倒计时里的「计时器」备注同一路文案（「将于 yyyy年MM月dd日 HH:mm:ss 结束」），
 * 由目标时刻实时算出，年月日时分秒一个不落，目标一变备注跟着变。
 */
private val AUTO_TARGET_REMARK = Regex("^将于 \\d{4}年\\d{2}月\\d{2}日 \\d{2}:\\d{2}:\\d{2} 结束$")

fun isAutoTargetRemark(text: String?): Boolean =
    text != null && AUTO_TARGET_REMARK.matches(text.trim())

fun targetTimeRemark(targetMillis: Long): String {
    if (targetMillis <= 0L) return ""
    val cal = Calendar.getInstance().apply { timeInMillis = targetMillis }
    return String.format(
        "将于 %04d年%02d月%02d日 %02d:%02d:%02d 结束",
        cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
        cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), cal.get(Calendar.SECOND)
    )
}

/**
 * v156：倒计时文字的「主题颜色」色板 —— 编辑页那颗颜色下拉框、列表卡片上新增的
 * 「颜色」按钮两处共用同一份（颜色只写一处，免得两边各改一半）。
 *
 * v1.0.0.113：七种颜色全部换成低饱和、不刺眼的柔色；名字保持不变，
 * 老数据里存着的旧亮色在读取时按同一位置映射过来，UI 卡片与悬浮窗一起变柔。
 *
 * v1.0.0.115：柔色直接当「名称文字」在深蓝黑玻璃卡上偏暗、看不清。新增一组
 * 与 ARGS 一一对应、色相不变但明度提高的标题色，只用在名称/标题文字上；
 * 倒计时数字仍用 ARGS 柔色（面积大、不刺眼），两处不再互相迁就。
 */
object ThemeColors {
    /** 七种柔和色（ARGB 高字节为不透明；别只写 6 位，否则整块直接变透明）。 */
    val ARGS: IntArray = if (EinkSkin.ENABLED) {
        // 墨水屏版：七种主题色全部收敛成纯黑，白底黑字对比度最高
        IntArray(7) { 0xFF000000.toInt() }
    } else intArrayOf(
        0xFF82C7C2.toInt(), 0xFF91C6A6.toInt(), 0xFFC39BB5.toInt(),
        0xFFD7C58A.toInt(), 0xFFD7A57B.toInt(), 0xFFCB8F8B.toInt(), 0xFFC9B47C.toInt()
    )
    val NAMES = arrayOf("青色", "绿色", "品红", "黄色", "橙色", "红色", "金色")

    /** v113 之前那七种刺眼亮色，按同一顺序用于老数据迁移。 */
    private val LEGACY_ARGS = intArrayOf(
        0xFF00FFFF.toInt(), 0xFF00FF00.toInt(), 0xFFFF00FF.toInt(),
        0xFFFFFF00.toInt(), 0xFFFF8000.toInt(), 0xFFFF0000.toInt(), 0xFFE8B94A.toInt()
    )

    /**
     * 把落盘的颜色规整到当前柔色板：
     * 已经是柔色就原样返回；命中旧亮色按同一序号换成柔色；其它异常值退回默认柔青。
     */
    fun normalize(argb: Int): Int {
        val i = ARGS.indexOfFirst { it == argb }
        if (i >= 0) return ARGS[i]
        val old = LEGACY_ARGS.indexOfFirst { it == argb }
        return if (old >= 0) ARGS[old] else ARGS[0]
    }

    /**
     * v1.0.0.115：标题（名称）文字专用提亮色，与 [ARGS] 一一对应、色相不变、明度提高。
     * 只给「名称文字」用 —— 柔色在深蓝黑玻璃卡上偏暗，名称字号又小，容易看不清；
     * 提亮后对比度上来了，但仍是低饱和色，不刺眼。倒计时数字继续用 [ARGS] 柔色。
     *
     * 提亮方法：把每路 RGB 朝白色按同一比例插值（这里 38%），保持色相与相对深浅。
     */
    val TITLE_ARGS: IntArray = if (EinkSkin.ENABLED) {
        IntArray(7) { 0xFF000000.toInt() }
    } else intArrayOf(
        0xFFB3DEDA.toInt(), // 青：由 82C7C2 提亮
        0xFFC2E0CD.toInt(), // 绿：由 91C6A6 提亮
        0xFFDBC0D3.toInt(), // 品红：由 C39BB5 提亮
        0xFFE8DDBA.toInt(), // 黄：由 D7C58A 提亮
        0xFFEACDB5.toInt(), // 橙：由 D7A57B 提亮
        0xFFE3B9B6.toInt(), // 红：由 CB8F8B 提亮
        0xFFE1D5B2.toInt()  // 金：由 C9B47C 提亮
    )

    /** 当前色值对应的名字（兼容旧亮色，挑不到就退回第一种，按钮上永远有字）。 */
    fun nameOf(argb: Int): String {
        val i = ARGS.indexOfFirst { it == argb }
        if (i >= 0) return NAMES[i]
        val old = LEGACY_ARGS.indexOfFirst { it == argb }
        return if (old >= 0) NAMES[old] else NAMES[0]
    }

    /** 名称文字用色：命中当前柔色 / 旧亮色都按同一序号返回提亮色，异常值退回第一种。 */
    fun titleColorOf(argb: Int): Int {
        val i = ARGS.indexOfFirst { it == argb }
        if (i >= 0) return TITLE_ARGS[i]
        val old = LEGACY_ARGS.indexOfFirst { it == argb }
        return if (old >= 0) TITLE_ARGS[old] else TITLE_ARGS[0]
    }
}

/**
 * 内置倒计时类型：系统自动维护目标时间、且不可删除（对应桌面版 BuiltInType 枚举）。
 */
object BuiltIn {
    const val NONE = 0   // 普通倒计时
    const val DAY = 1    // 当日倒计时：目标为「次日 00:00:00」（今日结束的那一刻）
    const val MONTH = 2  // 当月倒计时：目标为「次月 1 日 00:00:00」（本月结束的那一刻）
    const val HUADU = 3  // 华都云境悦府倒计时：固定目标 2026-10-31 00:00:00
    // ⚠️ v1.0.0.65 已退役：GTA6 倒计时整体删除、不可找回；编号 4 保留不回收，仅用于清理旧数据
    const val GTA6 = 4
    const val WEEK = 5   // 每周倒计时：目标为「下周一 00:00:00」（本周结束的那一刻）
    const val HOUR = 6   // 每小时倒计时：目标为「下一个整点 00:00」（本小时结束的那一刻）
    const val HALF_HOUR = 7 // 每半小时倒计时：目标为「下一个半点 30 分」（本半小时结束的那一刻）
    // 以下四条短周期倒计时（8 / 9 / 10 / 11 只能末尾追加，改小会顶掉旧数据里的类型号）
    const val MINUTE = 8    // 每分钟倒计时：目标为「下一个整分」（本分钟结束的那一刻）
    const val FIVE_MIN = 9  // 每 5 分钟倒计时：目标为下一个 5 分边界（:05 / :10 / …）
    const val TEN_MIN = 10  // 每 10 分钟倒计时：目标为下一个 10 分边界（:10 / :20 / …）
    // ⚠️ v159：「100年内倒计时」整个档位连同它的代码一起删了（展示名、数据字段、
    // 跨过重新起一轮那套逻辑全撤）。这里只留一个空号常量占位 —— 编号不回收、
    // 也不再有任何代码认它；老数据（builtIn = 12 那几条）启动时由
    // MainActivity.dropRetiredCentury() 清掉。
    const val CENTURY = 12
    // ---- v151：新加的一大批周期滚动型内置项（编号只能末尾追加，绝不回收） ----
    // 每 2 / 3 / 4 / 6 / 7 / 8 / 9 分钟：目标为「下一个 N 分边界」（从 00:00 起算的 N 分钟倍数），
    //   与「每5分钟 / 每10分钟 / 每半小时 / 每小时」一个路数（每2分钟 → 下一个 :02 / :04 …）
    // 每 2 / 3 / … / 23 小时：目标为「下一个 N 小时边界」（从 00:00 起算的 N 小时倍数，恒为整点），
    //   等价于把「每小时」那一档的步长从 1 小时换到 N 小时；逐条与每小时倒计时同款（跨过自动重新倒数）
    const val MIN_2 = 13   // 每2分钟倒计时：目标为下一个 2 分边界（:02 / :04…）
    const val MIN_3 = 14   // 每3分钟倒计时：目标为下一个 3 分边界（:03 / :06…）
    const val MIN_4 = 15   // 每4分钟倒计时：目标为下一个 4 分边界（:04 / :08…）
    const val MIN_6 = 16   // 每6分钟倒计时：目标为下一个 6 分边界（:06 / :012…）
    const val MIN_7 = 17   // 每7分钟倒计时：目标为下一个 7 分边界（:07 / :014…）
    const val MIN_8 = 18   // 每8分钟倒计时：目标为下一个 8 分边界（:08 / :016…）
    const val MIN_9 = 19   // 每9分钟倒计时：目标为下一个 9 分边界（:09 / :018…）
    const val HOUR_2 = 20   // 每2小时倒计时：目标为下一个 2 小时边界（整点）
    const val HOUR_3 = 21   // 每3小时倒计时：目标为下一个 3 小时边界（整点）
    const val HOUR_4 = 22   // 每4小时倒计时：目标为下一个 4 小时边界（整点）
    const val HOUR_5 = 23   // 每5小时倒计时：目标为下一个 5 小时边界（整点）
    const val HOUR_6 = 24   // 每6小时倒计时：目标为下一个 6 小时边界（整点）
    const val HOUR_7 = 25   // 每7小时倒计时：目标为下一个 7 小时边界（整点）
    const val HOUR_8 = 26   // 每8小时倒计时：目标为下一个 8 小时边界（整点）
    const val HOUR_9 = 27   // 每9小时倒计时：目标为下一个 9 小时边界（整点）
    const val HOUR_10 = 28   // 每10小时倒计时：目标为下一个 10 小时边界（整点）
    const val HOUR_11 = 29   // 每11小时倒计时：目标为下一个 11 小时边界（整点）
    const val HOUR_12 = 30   // 每12小时倒计时：目标为下一个 12 小时边界（整点）
    const val HOUR_13 = 31   // 每13小时倒计时：目标为下一个 13 小时边界（整点）
    const val HOUR_14 = 32   // 每14小时倒计时：目标为下一个 14 小时边界（整点）
    const val HOUR_15 = 33   // 每15小时倒计时：目标为下一个 15 小时边界（整点）
    const val HOUR_16 = 34   // 每16小时倒计时：目标为下一个 16 小时边界（整点）
    const val HOUR_17 = 35   // 每17小时倒计时：目标为下一个 17 小时边界（整点）
    const val HOUR_18 = 36   // 每18小时倒计时：目标为下一个 18 小时边界（整点）
    const val HOUR_19 = 37   // 每19小时倒计时：目标为下一个 19 小时边界（整点）
    const val HOUR_20 = 38   // 每20小时倒计时：目标为下一个 20 小时边界（整点）
    const val HOUR_21 = 39   // 每21小时倒计时：目标为下一个 21 小时边界（整点）
    const val HOUR_22 = 40   // 每22小时倒计时：目标为下一个 22 小时边界（整点）
    const val HOUR_23 = 41   // 每23小时倒计时：目标为下一个 23 小时边界（整点）
    // ---- v165：新加的「今年倒计时」（编号只能末尾追加，绝不回收）----
    const val YEAR = 42   // 今年倒计时：目标为「下一年 1 月 1 日 00:00:00」（今年结束的那一刻）
    // ---- 43 已退役：v174 新增、v176 删除的「华都云境悦府购买正计时」；编号保留不回收，仅用于清理旧数据 ----
    const val HUADU_BUY = 43
    // ---- 本轮新加的「华都云境悦府20日倒计时」：固定目标 2026-10-20 00:00:00，风格与 GTA6 一致（日子定死、不滚动、可改名/色/动画/备注/提示音），全部 11 显示模式可用，悬浮窗同步 ----
    const val HUADU_20 = 44
    const val HUADU_15 = 45
    const val HUADU_16 = 46
    const val HUADU_17 = 47
    const val HUADU_18 = 48
    const val HUADU_19 = 49
    // ---- 本轮新加的「华都云境悦府12/13/14日倒计时」：固定目标 2026-10-12/13/14 00:00:00，风格与 GTA6 一致（日子定死、不滚动、可改名/色/动画/备注/提示音），全部 11 显示模式可用，悬浮窗同步 ----
    const val HUADU_12 = 50
    const val HUADU_13 = 51
    const val HUADU_14 = 52
    // ---- 本轮新加的「华都云境悦府21日 / 28日星期三倒计时」：固定目标 2026-10-21 / 28 00:00:00，风格与 GTA6 一致（日子定死、不滚动、可改名/色/动画/备注/提示音），全部 11 显示模式可用，悬浮窗同步；归零不自动删（GTA6 风格） ----
    const val HUADU_21 = 53
    const val HUADU_28 = 54
    // ---- 双11 / 双12 倒计时（编号只能末尾追加，绝不回收）----
    // ⚠️ v1.0.0.65 已退役：双11 整体删除、不可找回；编号 55 保留不回收，仅用于清理旧数据。
    const val DOUBLE_11 = 55
    // ⚠️ v1.0.0.65（203）：双12 改为「固定目标 2026-12-12 00:00:00」，不再滚动到下一年。
    // 与 11/22 两档同款：归零即自动删除、且不可找回（见 CountdownStore.reapCompletedMissions）。
    // 出厂顺序仍在当月之后：11/22 两档 → 双12 → 今年。
    const val DOUBLE_12 = 56
    // ---- v199：2026-11-22 拿药相关的两档内置倒计时（编号只能末尾追加，绝不回收）----
    // 零点档：固定目标 2026-11-22 00:00:00，附带「每 X 小时 / 每 X 分钟提醒一次」选项
    //   （见 PickupReminder），提醒内容「别忘了2026年11月22日下午去九江院区拿药」；
    // 下午1点半档：固定目标 2026-11-22 13:30:00。
    // 两档都是 GTA6 风格：日子定死不滚动、可改名 / 色 / 动画 / 备注 / 提示音、
    //   全部显示模式可用、悬浮窗同步；且归零即自动删除（见 CountdownStore.reapCompletedMissions）。
    // 出厂顺序：当月 → 11月22日零点 → 11月22日下午1点半 → 双12 → 今年（GTA6 / 双11 已于 v1.0.0.65 下线）。
    const val NOV22 = 57
    const val NOV22_1330 = 58
    // ---- v1.0.0.67：中国农历二十四节气（2026 + 2027 各 24 档，编号只末尾追加、绝不回收）----
    // 每档与普通倒计时完全同款：11 种显示模式全开、可改名/色/动画/备注/提示音、悬浮窗同步；
    // 日子定死不滚动（目标为该节气的精确交节时刻，北京时间），跨过之后停在 0、不自动删除。
    const val JIEQI_2026_FIRST = 59
    const val JIEQI_2026_LAST = 82
    const val JIEQI_2027_FIRST = 83
    const val JIEQI_2027_LAST = 106

    // v1.0.0.67（208）：农历新年两档 —— 除夕（腊月最后一天）与春节初一（正月初一）。
    // 只末尾追加，编号不回收；与「今年倒计时」同款滚动路数，归零自动跳下一年。
    const val CHUXI = 107
    const val SPRING_FESTIVAL = 108
    // ---- v1.0.0.108：每周三晚上8点倒计时（编号只能末尾追加，绝不回收）----
    // 与「每周倒计时」同款周期滚动：目标为「本周三 20:00」（本周三没到就今晚 8 点，
    // 过了就下周三 20:00），归零那一帧系统自己推到下一周，卡片 / 悬浮窗与其它内置项同款。
    const val WEDNESDAY_20 = 109
    // ---- v1.0.0.123（versionCode 265）：元旦倒计时（公历 1 月 1 日 00:00，北京时间）----
    // 与除夕 / 春节初一完全同款：归零自动跳下一年、标题与备注跟随目标年份、
    // 滚动型不给换音入口、出厂登记保证全新安装 / 覆盖安装可找回、悬浮窗同步。
    const val NEW_YEAR_DAY = 110

    /**
     * 是不是二十四节气档。
     * v1.0.0.123（versionCode 267）：2026 那 24 档已整体下线（它们在 2026 年过后会滚进
     * 2027 年，与 2027 档标题 / 目标时刻 / 备注完全重合，造成「两个相同倒计时」）；
     * 常量 59..82 照旧留着不回收，供老数据识别与启动清理，出厂清单只保留 2027 这 24 档。
     */
    fun isJieqi(type: Int): Boolean = type in JIEQI_2026_FIRST..JIEQI_2027_LAST

    /** 是不是农历新年档（除夕 / 春节初一）。 */
    fun isLunarNewYear(type: Int): Boolean = type == CHUXI || type == SPRING_FESTIVAL

    /** 是不是公历元旦档（每年 1 月 1 日 00:00）。 */
    fun isNewYearDay(type: Int): Boolean = type == NEW_YEAR_DAY

    /**
     * 春节（正月初一）公历日期表：年 → [月, 日]（北京时间）。
     * 2022–2050 取自紫金山天文台《中国天文年历》口径的权威查表值；
     * 2051 起按「十九年七闰」近似（春节每 19 年公历日期几乎重合，误差 ≤ 1 天）折回表内。
     * 表头多带 2022–2025 四年，正是为了让 19 年周期折回来一定落在表内，绝不出现死循环。
     */
    private val SPRING_DATES = arrayOf(
        2022 to intArrayOf(2, 1), 2023 to intArrayOf(1, 22),
        2024 to intArrayOf(2, 10), 2025 to intArrayOf(1, 29),
        2026 to intArrayOf(2, 17), 2027 to intArrayOf(2, 6),
        2028 to intArrayOf(1, 26), 2029 to intArrayOf(2, 13),
        2030 to intArrayOf(2, 3), 2031 to intArrayOf(1, 23),
        2032 to intArrayOf(2, 11), 2033 to intArrayOf(1, 31),
        2034 to intArrayOf(2, 19), 2035 to intArrayOf(2, 8),
        2036 to intArrayOf(1, 28), 2037 to intArrayOf(2, 15),
        2038 to intArrayOf(2, 4), 2039 to intArrayOf(1, 24),
        2040 to intArrayOf(2, 12), 2041 to intArrayOf(2, 1),
        2042 to intArrayOf(1, 22), 2043 to intArrayOf(2, 10),
        2044 to intArrayOf(1, 30), 2045 to intArrayOf(2, 17),
        2046 to intArrayOf(2, 6), 2047 to intArrayOf(1, 26),
        2048 to intArrayOf(2, 14), 2049 to intArrayOf(2, 2),
        2050 to intArrayOf(1, 23)
    )

    /** 某年春节（正月初一）的公历 [月, 日]；表外年份按 19 年周期折回表内。 */
    private fun springDateOf(year: Int): IntArray {
        for ((y, md) in SPRING_DATES) if (y == year) return md
        var y = year
        // 表覆盖 2022..2050 连续 29 年，跨度大于 19：无论从哪一年折回来都必落在表内。
        while (y > 2050) y -= 19
        while (y < 2022) y += 19
        for ((yy, md) in SPRING_DATES) if (yy == y) return md
        return intArrayOf(2, 17) // 理论不可达
    }

    /**
     * 农历新年档「当前时刻之后最近的一次」目标时刻（北京时间 00:00:00）。
     * 春节 = 正月初一那天 00:00；除夕 = 春节前一天 00:00（腊月最后一天，2026 年是腊月廿九）。
     * 与「今年倒计时」同一路数：跨过之后自动把目标推到下一年，不停在 0。
     */
    private fun lunarNewYearNextMillis(type: Int, now: Long): Long {
        var last = 0L
        for (year in 2026..(2026 + 200)) {
            val md = springDateOf(year)
            val spring = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"))
            spring.clear()
            spring.set(year, md[0] - 1, md[1], 0, 0, 0)
            spring.set(Calendar.MILLISECOND, 0)
            val t = if (type == SPRING_FESTIVAL) spring.timeInMillis else {
                spring.add(Calendar.DAY_OF_MONTH, -1) // 除夕 = 春节前一天
                spring.timeInMillis
            }
            last = t
            if (t > now) return t
        }
        return last
    }

    /** 归零跳年后给农历新年档动态生成的备注：跟随目标所在的公历年份。 */
    fun lunarNewYearRemark(type: Int, targetMillis: Long): String {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"))
        cal.timeInMillis = targetMillis
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val label = if (type == CHUXI) "除夕" else "春节初一"
        return "距离${year}年${label}（${month}月${day}日 00:00）结束"
    }

    /**
     * v1.0.0.123（versionCode 265）：元旦档「当前时刻之后最近的一次」目标时刻
     * （每年 1 月 1 日 00:00:00，北京时间 UTC+8，与除夕同一时区口径）。
     * 归零自动跳到下一年，不停在 0；当前 2026 年内取到 2027-01-01 00:00，
     * 于是出厂标题就是「2027年元旦倒计时」。
     */
    private fun newYearDayNextMillis(now: Long): Long {
        val tz = TimeZone.getTimeZone("GMT+08:00")
        val cal = Calendar.getInstance(tz)
        var last = 0L
        for (year in 2027..(2027 + 200)) {
            cal.clear()
            cal.set(year, Calendar.JANUARY, 1, 0, 0, 0)
            cal.set(Calendar.MILLISECOND, 0)
            last = cal.timeInMillis
            if (last > now) return last
        }
        return last
    }

    /** 元旦档归零跳年后动态生成的备注，与除夕同一句式。 */
    fun newYearDayRemark(targetMillis: Long): String {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"))
        cal.timeInMillis = targetMillis
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        return "距离${year}年元旦（${month}月${day}日 00:00）结束"
    }

    private val JIEQI_NAMES = arrayOf(
        "小寒", "大寒", "立春", "雨水", "惊蛰", "春分", "清明", "谷雨",
        "立夏", "小满", "芒种", "夏至", "小暑", "大暑", "立秋", "处暑",
        "白露", "秋分", "寒露", "霜降", "立冬", "小雪", "大雪", "冬至"
    )

    /** 交节时刻（北京时间 UTC+8）：月、日、时、分；2026 前 24 项、2027 后 24 项。 */
    private val JIEQI_TIMES = arrayOf(
        // 2026：紫金山天文台 2026-01-03 权威发布，精确到分
        intArrayOf(1, 5, 16, 23), intArrayOf(1, 20, 9, 45),
        intArrayOf(2, 4, 4, 2), intArrayOf(2, 18, 23, 52),
        intArrayOf(3, 5, 21, 59), intArrayOf(3, 20, 22, 46),
        intArrayOf(4, 5, 2, 40), intArrayOf(4, 20, 9, 39),
        intArrayOf(5, 5, 19, 49), intArrayOf(5, 21, 8, 37),
        intArrayOf(6, 5, 23, 48), intArrayOf(6, 21, 16, 25),
        intArrayOf(7, 7, 9, 57), intArrayOf(7, 23, 3, 13),
        intArrayOf(8, 7, 19, 43), intArrayOf(8, 23, 10, 19),
        intArrayOf(9, 7, 22, 41), intArrayOf(9, 23, 8, 5),
        intArrayOf(10, 8, 14, 29), intArrayOf(10, 23, 17, 38),
        intArrayOf(11, 7, 17, 52), intArrayOf(11, 22, 15, 23),
        intArrayOf(12, 7, 10, 53), intArrayOf(12, 22, 4, 50),
        // 2027：多份万年历交叉核对一致的分钟值
        intArrayOf(1, 5, 22, 10), intArrayOf(1, 20, 15, 30),
        intArrayOf(2, 4, 9, 46), intArrayOf(2, 19, 5, 33),
        intArrayOf(3, 6, 3, 40), intArrayOf(3, 21, 4, 25),
        intArrayOf(4, 5, 8, 18), intArrayOf(4, 20, 15, 18),
        intArrayOf(5, 6, 1, 25), intArrayOf(5, 21, 14, 18),
        intArrayOf(6, 6, 5, 26), intArrayOf(6, 21, 22, 11),
        intArrayOf(7, 7, 15, 37), intArrayOf(7, 23, 9, 5),
        intArrayOf(8, 8, 1, 27), intArrayOf(8, 23, 16, 14),
        intArrayOf(9, 8, 4, 28), intArrayOf(9, 23, 14, 2),
        intArrayOf(10, 8, 20, 17), intArrayOf(10, 23, 23, 33),
        intArrayOf(11, 7, 23, 39), intArrayOf(11, 22, 21, 16),
        intArrayOf(12, 7, 16, 38), intArrayOf(12, 22, 10, 42)
    )

    /** 某节气档在时刻表里的下标（0~23 = 2026，24~47 = 2027）。 */
    private fun jieqiIndex(type: Int): Int =
        if (type <= JIEQI_2026_LAST) type - JIEQI_2026_FIRST
        else type - JIEQI_2027_FIRST + 24

    /**
     * v1.0.0.69：节气标题里的年份取「当前目标时刻」所在的公历年份（北京时间），
     * 这样归零跳到下一年的同一节气后，标题年份会跟着目标一起变，不会永远停在出厂那年。
     * targetMillis <= 0（老数据 / 仅按类型问名字）时退回 2026 / 2027 的出厂年份。
     */
    fun jieqiYear(type: Int, targetMillis: Long = 0L): Int {
        if (targetMillis > 0) {
            val cal = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"))
            cal.timeInMillis = targetMillis
            return cal.get(Calendar.YEAR)
        }
        return if (type <= JIEQI_2026_LAST) 2026 else 2027
    }

    /** v1.0.0.69：按目标时刻生成节气标题，如「2027年小寒倒计时」。 */
    fun jieqiTitle(type: Int, targetMillis: Long = 0L): String {
        if (!isJieqi(type)) return ""
        return "${jieqiYear(type, targetMillis)}年${JIEQI_NAMES[jieqiIndex(type) % 24]}倒计时"
    }

    /** v1.0.0.71：农历新年档（除夕 / 春节初一）目标时刻所在的公历年份（北京时间）。 */
    fun lunarNewYearYear(type: Int, targetMillis: Long): Int {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"))
        cal.timeInMillis = targetMillis
        return cal.get(Calendar.YEAR)
    }

    /** v1.0.0.71 / v265：归零跳年需要自动改年份的几档（48 节气 + 除夕 + 春节初一 + 元旦）。 */
    fun isAutoYear(type: Int): Boolean = isJieqi(type) || isLunarNewYear(type) || isNewYearDay(type)

    /** 当前目标所在年份；老数据（targetMillis<=0）退回出厂年份。 */
    fun autoYearOf(type: Int, targetMillis: Long = 0L): Int = when {
        isJieqi(type) -> jieqiYear(type, targetMillis)
        isLunarNewYear(type) -> if (targetMillis > 0) lunarNewYearYear(type, targetMillis) else 2026
        isNewYearDay(type) -> if (targetMillis > 0) lunarNewYearYear(type, targetMillis) else 2027
        else -> 0
    }

    /**
     * 带年份的标题。48 节气沿用 jieqiTitle；除夕 / 春节初一 / 元旦出厂名不带年份，
     * 但目标时间一确定就补上「20xx年」前缀，归零跳年时再整体替换成新年份。
     * targetMillis=0 时返回不带年份的出厂名，供下拉框 / 恢复内置对话框使用。
     */
    fun autoYearTitle(type: Int, targetMillis: Long = 0L): String = when {
        isJieqi(type) -> jieqiTitle(type, targetMillis)
        type == CHUXI -> if (targetMillis > 0) "${autoYearOf(type, targetMillis)}年除夕倒计时" else "除夕倒计时"
        type == SPRING_FESTIVAL ->
            if (targetMillis > 0) "${autoYearOf(type, targetMillis)}年春节初一倒计时" else "春节初一倒计时"
        type == NEW_YEAR_DAY ->
            if (targetMillis > 0) "${autoYearOf(type, targetMillis)}年元旦倒计时" else "元旦倒计时"
        else -> ""
    }

    /**
     * v1.0.0.123（versionCode 266）：出厂卡片名。
     * 跳年档按当前目标时刻带年份（如「2027年元旦倒计时」「2027年除夕倒计时」），
     * 其余档照旧用 [nameOf] 的短名；[autoYearTitle] 传 0 仍返回不带年份的短名，
     * 供「出厂短名」判定使用。
     */
    fun factoryTitle(type: Int): String {
        val target = fixedTargetMillis(type)
        return if (isAutoYear(type) && target != null) autoYearTitle(type, target) else nameOf(type)
    }

    /** 除夕 / 春节初一 / 元旦不带年份的出厂备注，用来判定「这是默认备注、可以自动改年份」。 */
    fun plainRemark(type: Int): String = when (type) {
        CHUXI -> "距离除夕（农历腊月最后一天）"
        SPRING_FESTIVAL -> "距离春节初一（农历正月初一）"
        NEW_YEAR_DAY -> "距离元旦（公历1月1日）"
        else -> ""
    }

    /**
     * 归零跳年后写回卡片的默认备注（措辞照旧，只把年份换成目标所在年）。
     * 节气用目标实际交节时刻，农历新年 / 元旦沿用带日期说明的出厂文案。
     */
    fun autoYearRemark(type: Int, targetMillis: Long): String {
        if (targetMillis <= 0 || !isAutoYear(type)) return ""
        val cal = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"))
        cal.timeInMillis = targetMillis
        val year = cal.get(Calendar.YEAR)
        if (isJieqi(type)) {
            val name = JIEQI_NAMES[jieqiIndex(type) % 24]
            val month = cal.get(Calendar.MONTH) + 1
            val day = cal.get(Calendar.DAY_OF_MONTH)
            val hh = String.format("%02d", cal.get(Calendar.HOUR_OF_DAY))
            val mm = String.format("%02d", cal.get(Calendar.MINUTE))
            return "距离${year}年${name}（${month}月${day}日 ${hh}:${mm}）"
        }
        return when (type) {
            CHUXI -> "距离${year}年除夕（农历腊月最后一天）"
            SPRING_FESTIVAL -> "距离${year}年春节初一（农历正月初一）"
            NEW_YEAR_DAY -> "距离${year}年元旦（公历1月1日）"
            else -> ""
        }
    }

    /** 节气档的「年月日 时分」文案，卡片备注与出厂备注共用。 */
    fun jieqiText(type: Int): String {
        if (!isJieqi(type)) return ""
        val i = jieqiIndex(type)
        val t = JIEQI_TIMES[i]
        val year = if (i < 24) 2026 else 2027
        val hh = if (t[2] < 10) "0${t[2]}" else "${t[2]}"
        val mm = if (t[3] < 10) "0${t[3]}" else "${t[3]}"
        return "${year}年${JIEQI_NAMES[i % 24]}（${t[0]}月${t[1]}日 ${hh}:${mm}）"
    }

    /**
     * v1.0.0.67（207）：该节气档「当前时刻之后最近的一次交节时刻」（北京时间 UTC+8）。
     * 2026 / 2027 用紫金山天文台精确表；跨过 2027 之后沿用 2027 同节气的月日时分逐年递推，
     * 于是一档归零后能一年一年自动往下跳（与「今年倒计时」同一路数），不会停在 0。
     * v267：出厂清单已只留 2027 这 24 档，2026 档仅用于老数据识别 / 清理。
     */
    private fun jieqiNextMillis(type: Int, now: Long): Long {
        val idx = jieqiIndex(type)
        val qi = idx % 24
        val startYear = if (idx < 24) 2026 else 2027
        var last = 0L
        for (year in startYear..(startYear + 200)) {
            val t = JIEQI_TIMES[if (year == 2026) qi else 24 + qi]
            val cal = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"))
            cal.clear()
            cal.set(year, t[0] - 1, t[1], t[2], t[3], 0)
            cal.set(Calendar.MILLISECOND, 0)
            last = cal.timeInMillis
            if (last > now) return last
        }
        return last
    }

    /** 归零跳年后给节气档动态生成的备注：跟随目标时刻所在年份，风格与其它滚动档一致。 */
    fun jieqiRemark(type: Int, targetMillis: Long): String {
        if (!isJieqi(type)) return ""
        val qi = jieqiIndex(type) % 24
        val cal = Calendar.getInstance(TimeZone.getTimeZone("GMT+08:00"))
        cal.timeInMillis = targetMillis
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val hh = cal.get(Calendar.HOUR_OF_DAY)
        val mm = cal.get(Calendar.MINUTE)
        return "距离${year}年${JIEQI_NAMES[qi]}（${month}月${day}日 ${String.format("%02d", hh)}:${String.format("%02d", mm)}）结束"
    }

    /**
     * v1.0.0.108：本周三 20:00 的目标时刻（本地时区，和用户选的时间一致）。
     * 今天周三且还没到 8 点 → 今晚 8 点；否则顺延到下周周三 20:00。
     * 归零的那一帧由 fixedTargetMillis 每帧重算，自动进下一周，不会停在 0。
     */
    private fun wednesday20NextMillis(now: Long): Long {
        val cal = Calendar.getInstance()
        cal.firstDayOfWeek = Calendar.MONDAY
        cal.set(Calendar.DAY_OF_WEEK, Calendar.WEDNESDAY)
        cal.set(Calendar.HOUR_OF_DAY, 20)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_MONTH, 7)
        return cal.timeInMillis
    }

    /**
     * 固定目标时间的内置项（不随日期滚动）：返回 epoch 毫秒；滚动型内置项返回 null。
     * 按本地时区构造，与用户在日期时间选择器里选到的时刻一致；秒 / 毫秒恒为 0，
     * 保证与列表中其它倒计时一样对齐整秒，走秒完全同步。
     */
    fun fixedTargetMillis(type: Int): Long? {
        // 节气是北京时间的天文瞬间：用固定 UTC+8 构造，设备处于其它时区时也对应同一时刻。
        // v1.0.0.67（207）：归零后自动跳下一年 —— 取「当前时刻之后最近的一次该节气交节时刻」，
        // 与「今年倒计时」同款路数：归零那一帧系统自己把目标推到下一格，不会停在 0 上。
        if (isJieqi(type)) return jieqiNextMillis(type, System.currentTimeMillis())
        // v1.0.0.67（208）：除夕 / 春节初一与「今年倒计时」同款 —— 归零自动把目标推到下一年。
        if (isLunarNewYear(type)) return lunarNewYearNextMillis(type, System.currentTimeMillis())
        // v1.0.0.123（versionCode 265）：元旦，每年 1 月 1 日 00:00（北京时间），归零自动跳下一年。
        if (isNewYearDay(type)) return newYearDayNextMillis(System.currentTimeMillis())
        // v1.0.0.108：每周三晚上8点，取「当前时刻之后最近的一个周三 20:00」，归零自动进下一周。
        if (type == WEDNESDAY_20) return wednesday20NextMillis(System.currentTimeMillis())
        val cal = Calendar.getInstance()
        cal.clear()
        when (type) {
            HUADU -> cal.set(2026, Calendar.OCTOBER, 31, 0, 0, 0)
            GTA6 -> cal.set(2026, Calendar.NOVEMBER, 19, 8, 0, 0)
            NOV22 -> cal.set(2026, Calendar.NOVEMBER, 22, 0, 0, 0)
            NOV22_1330 -> cal.set(2026, Calendar.NOVEMBER, 22, 13, 30, 0)
            DOUBLE_12 -> cal.set(2026, Calendar.DECEMBER, 12, 0, 0, 0)  // v203：双12 归零即删
            HUADU_20 -> cal.set(2026, Calendar.OCTOBER, 20, 0, 0, 0)
            HUADU_15 -> cal.set(2026, Calendar.OCTOBER, 15, 0, 0, 0)
            HUADU_16 -> cal.set(2026, Calendar.OCTOBER, 16, 0, 0, 0)
            HUADU_17 -> cal.set(2026, Calendar.OCTOBER, 17, 0, 0, 0)
            HUADU_18 -> cal.set(2026, Calendar.OCTOBER, 18, 0, 0, 0)
            HUADU_19 -> cal.set(2026, Calendar.OCTOBER, 19, 0, 0, 0)
            HUADU_12 -> cal.set(2026, Calendar.OCTOBER, 12, 0, 0, 0)
            HUADU_13 -> cal.set(2026, Calendar.OCTOBER, 13, 0, 0, 0)
            HUADU_14 -> cal.set(2026, Calendar.OCTOBER, 14, 0, 0, 0)
            HUADU_21 -> cal.set(2026, Calendar.OCTOBER, 21, 0, 0, 0)
            HUADU_28 -> cal.set(2026, Calendar.OCTOBER, 28, 0, 0, 0)
            HUADU_BUY -> cal.set(2025, Calendar.APRIL, 20, 17, 30, 0)
            else -> return null
        }
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * 该类型是不是「周期滚动型」内置项：目标时刻由系统一格格往下跳（每小时 / 每半小时 /
     * 每分钟 …），而不是像华都云境悦府、GTA6 那样日子早就定死不动。
     */
    fun isRolling(type: Int): Boolean =
        type != NONE && type != HUADU && type != GTA6 && type != HUADU_20 && type != HUADU_BUY &&
        type != HUADU_15 && type != HUADU_16 && type != HUADU_17 && type != HUADU_18 && type != HUADU_19 &&
        type != HUADU_12 && type != HUADU_13 && type != HUADU_14 &&
        type != HUADU_21 && type != HUADU_28 &&
        type != NOV22 && type != NOV22_1330 &&
        type != DOUBLE_12 &&  // v203：固定目标，归零即删，不再接下一年
        !isJieqi(type)  // v1.0.0.67：节气是定死的交节时刻，不滚动

    /** 是否为「正计时」内置项（华都云境悦府购买正计时）：方向与普通倒计时相反，显示「自起点至今已过去多久」。 */
    fun isCountUp(type: Int): Boolean = type == HUADU_BUY

    /**
     * 周期滚动型内置项的那「一格」有多长（分钟）：非周期滚动型恒返回 0。
     * 每分钟 1 分、每5分钟 5 分、每10分钟 10 分、每半小时 30 分、每小时 60 分；
     * v151 新加的每 2~9 分钟就是 2~9 分、每 2~23 小时就是 120~1380 分。
     * 目标时刻一律是「向上取整到从 00:00 起算的边界」——
     * 「每2分钟」就是 :02 / :04 / …，「每2小时」就是 02:00 / 04:00 / …，
     * 「每23小时」就是当日 23:00 → 次日 22:00 → …（v153 修：小时档以前被错压成下一个整点）。
     * 与「每5分钟」「每半小时」那一脉的规矩一模一样。
     */
    fun stepMinutes(type: Int): Int = when (type) {
        MINUTE -> 1
        FIVE_MIN -> 5
        TEN_MIN -> 10
        HALF_HOUR -> 30
        HOUR -> 60
        in MIN_2..MIN_9 -> type - MIN_2 + 2            // 每2分钟 2 分 … 每9分钟 9 分
        in HOUR_2..HOUR_23 -> (type - HOUR_2 + 2) * 60 // 每2小时 120 分 … 每23小时 1380 分
        else -> 0
    }

    /** 内置类型的展示名：卡片标题、下拉框、恢复内置对话框共用这一份，别在各处各写一遍。 */
    /** targetMillis 传入时，节气档按目标年份生成标题（v1.0.0.69 跳年自动改标题年份）。 */
    fun nameOf(type: Int, targetMillis: Long = 0L): String = when (type) {
        NONE -> "普通倒计时"
        DAY -> "当日倒计时"
        MONTH -> "当月倒计时"
        HUADU -> "华都云境悦府倒计时"
        GTA6 -> "GTA6倒计时"
        HUADU_20 -> "华都云境悦府20日倒计时"
        HUADU_15 -> "华都云境悦府15日倒计时"
        HUADU_16 -> "华都云境悦府16日倒计时"
        HUADU_17 -> "华都云境悦府17日倒计时"
        HUADU_18 -> "华都云境悦府18日倒计时"
        HUADU_19 -> "华都云境悦府19日倒计时"
        HUADU_12 -> "华都云境悦府12日倒计时"
        HUADU_13 -> "华都云境悦府13日倒计时"
        HUADU_14 -> "华都云境悦府14日星期三倒计时"
        HUADU_21 -> "华都云境悦府21日星期三倒计时"
        HUADU_28 -> "华都云境悦府28日星期三倒计时"
        WEEK -> "每周倒计时"
        WEDNESDAY_20 -> "每周三晚上8点倒计时"
        HOUR -> "每小时倒计时"
        HALF_HOUR -> "每半小时倒计时"
        MINUTE -> "每分钟倒计时"
        FIVE_MIN -> "每5分钟倒计时"
        TEN_MIN -> "每10分钟倒计时"
        MIN_2 -> "每2分钟倒计时"
        MIN_3 -> "每3分钟倒计时"
        MIN_4 -> "每4分钟倒计时"
        MIN_6 -> "每6分钟倒计时"
        MIN_7 -> "每7分钟倒计时"
        MIN_8 -> "每8分钟倒计时"
        MIN_9 -> "每9分钟倒计时"
        HOUR_2 -> "每2小时倒计时"
        HOUR_3 -> "每3小时倒计时"
        HOUR_4 -> "每4小时倒计时"
        HOUR_5 -> "每5小时倒计时"
        HOUR_6 -> "每6小时倒计时"
        HOUR_7 -> "每7小时倒计时"
        HOUR_8 -> "每8小时倒计时"
        HOUR_9 -> "每9小时倒计时"
        HOUR_10 -> "每10小时倒计时"
        HOUR_11 -> "每11小时倒计时"
        HOUR_12 -> "每12小时倒计时"
        HOUR_13 -> "每13小时倒计时"
        HOUR_14 -> "每14小时倒计时"
        HOUR_15 -> "每15小时倒计时"
        HOUR_16 -> "每16小时倒计时"
        HOUR_17 -> "每17小时倒计时"
        HOUR_18 -> "每18小时倒计时"
        HOUR_19 -> "每19小时倒计时"
        HOUR_20 -> "每20小时倒计时"
        HOUR_21 -> "每21小时倒计时"
        HOUR_22 -> "每22小时倒计时"
        HOUR_23 -> "每23小时倒计时"
        YEAR -> "今年倒计时"
        DOUBLE_11 -> "双11倒计时"
        DOUBLE_12 -> "双12倒计时"
        NOV22 -> "11月22日零点倒计时"
        NOV22_1330 -> "11月22日下午1点半倒计时"
        HUADU_BUY -> "华都云境悦府购买正计时"
        in JIEQI_2026_FIRST..JIEQI_2026_LAST,
        in JIEQI_2027_FIRST..JIEQI_2027_LAST ->
            jieqiTitle(type, targetMillis)
        // v1.0.0.71：传了目标时刻就带年份（跳年自动改），不传仍是出厂短名
        CHUXI, SPRING_FESTIVAL, NEW_YEAR_DAY -> autoYearTitle(type, targetMillis)
        else -> "内置倒计时"
    }
}

/**
 * 全局统一的「整秒时钟」。
 *
 * 任何刷新路径（列表每帧刷新、整表重建、悬浮窗、服务）都取这里的值：
 * 它把当前时刻向下对齐到整秒，因此**同一秒内无论被调用多少次，返回值完全相同**。
 * 这样即使两条目在不同的代码路径、相差几百毫秒被刷新，算出的秒数也必然一致。
 */
object AlignedClock {
    fun now(): Long = Math.floorDiv(System.currentTimeMillis(), 1000L) * 1000L
}

/**
 * 把时间戳对齐到「整分」（秒、毫秒归零）。
 *
 * 界面上的日期时间选择器只能选到分钟，理论上目标时间的秒/毫秒都应为 0；
 * 早期版本留下的历史数据却带着秒和毫秒尾数，会让各条目的秒数永远差那么几秒。
 * 这里按「四舍五入到最近的整分」抹平，最多偏移 30 秒，肉眼几乎无感。
 */
fun alignToMinute(timeMillis: Long): Long {
    if (timeMillis <= 0) return timeMillis
    return Math.floorDiv(timeMillis + 30000L, 60000L) * 60000L
}

/**
 * 单个倒计时数据模型。字段与 Win11 桌面版保持一致。
 */
data class Countdown(
    var id: String = UUID.randomUUID().toString(),
    var title: String = "",
    var targetTime: Long = 0L,                 // 目标时间，epoch 毫秒
    var customColorArgb: Int = ThemeColors.ARGS[0], // 主题颜色（默认值：柔青色）
    var displayMode: Int = 0,                  // 显示模式（见 CountdownFormatter.MODE_NAMES）
    var isVisible: Boolean = true,             // 是否在悬浮窗显示
    var remark: String = "",                   // 备注
    var soundUri: String? = null,              // 自定义提示音 URI；null = 默认提示音
    var isTopMost: Boolean = false,            // 置顶（安卓层叠顺序由 WindowManager 决定，预留）
    var finished: Boolean = false,             // 是否已归零（用于只播放一次提示音）
    var opacity: Int = 100,                    // 悬浮窗玻璃底不透明度百分比（20..100，100=完全不透明）；只淡化玻璃，倒计时数字不受影响
    var collapsed: Boolean = false,            // 是否已收缩为小条（仅显示标题栏）
    var posX: Int = -1,                        // 悬浮窗位置 X（<0 表示未保存，使用默认错开位置）
    var posY: Int = -1,                        // 悬浮窗位置 Y
    var builtIn: Int = BuiltIn.NONE,           // 内置倒计时类型（见 BuiltIn）；旧数据缺省为普通倒计时
    var builtInManual: Boolean = false,        // 内置项被用户自己指定了时刻：不再自动滚动，但仍是内置项
    var animStyle: Int = AnimStyle.NONE,        // 跳秒动画样式（见 AnimStyle）；旧数据缺省为无动画
    var loop: Boolean = false,                 // v163：归零后要不要自动重新起一轮（true = 归零接着从头倒）
    var loopSpan: Long = 0L,                   // v163：循环那一轮的总时长（毫秒）；loop 关着时用不上
    var soundEnabled: Boolean = false,         // v163：内置项自己那颗「启用自定义提示音」开关；旧数据按老口径落地
    var paused: Boolean = false,               // v177：华都云境悦府购买正计时「暂停/开始」开关
    var pausedAt: Long = 0L,                   // v177：暂停那一刻的墙钟毫秒，用于恢复/冻结显示
    // v1.0.0.79：计时器（加号菜单新建的那种）的原始时长。>0 表示该条要精确到秒，
    // 读取时不能被 alignToMinute() 抹掉尾数（普通倒计时仍按老规矩对齐整分）。
    var timerDurationMillis: Long = 0L,
    // v1.0.0.121：内置倒计时「归零后是否删除」。true = 归零即从列表删掉、写不可找回标记，
    // 重装 / 覆盖安装 / 「找回小内置」都不会再把它带回来；false（默认）= 归零后照旧保留。
    // 普通倒计时用不上这一格，保存时一律落 false。
    var deleteOnDone: Boolean = false,
) {
    /** 是否为系统内置倒计时（当日 / 当月 / 华都云境悦府 / GTA6）——内置项不可删除 */
    fun isBuiltIn(): Boolean = builtIn != BuiltIn.NONE

    /**
     * 是否为「周期滚动型」内置倒计时（每分钟 / 每5分钟 / 每10分钟 / 每半小时 /
     * 每小时 / 当日 / 每周 / 当月）——这一类的目标时刻由系统一格格往下跳，
     * 归零时只响默认提示音，界面上不提供换音入口。
     * 华都云境悦府 / GTA6 这类「固定目标」内置项：日子是早就定死的，
     * 不跟着日期一格格跳，它们的提示音照旧可挑（见 MainActivity / AddEditActivity）。
     */
    fun isPeriodicBuiltIn(): Boolean = builtIn in intArrayOf(
        BuiltIn.MINUTE, BuiltIn.FIVE_MIN, BuiltIn.TEN_MIN, BuiltIn.HALF_HOUR,
        BuiltIn.HOUR, BuiltIn.DAY, BuiltIn.WEEK, BuiltIn.MONTH,
        BuiltIn.WEDNESDAY_20,  // v1.0.0.108：每周三晚上8点，与每周同脉（归零自动进下一周）
        BuiltIn.YEAR,  // v165：今年倒计时与每小时同脉（归零自动进下一年），不给换音入口
        BuiltIn.CHUXI, BuiltIn.SPRING_FESTIVAL,  // v208：除夕 / 春节初一与今年同款，不给换音入口
        BuiltIn.NEW_YEAR_DAY,  // v265：元旦与除夕同款滚动，不给换音入口
        BuiltIn.DOUBLE_11  // 双11（已退役）；双12 自 203 起是固定目标，可按固定档挑提示音
    ) || builtIn in BuiltIn.MIN_2..BuiltIn.HOUR_23  // v151：每2~9分钟 / 每2~23小时，一律同款不给换音


    /**
     * v163：这一条要不要「启用自定义提示音」—— 编辑页那两颗挑音按钮、以及主界面卡片上
     * 那颗「提示音名称」都按这一行说话。
     * 普通倒计时恒为 true（照旧直接给着）；内置这一档由它自己那颗「启用自定义提示音」
     * 开关定（soundEnabled）：开关开着才摆、才在主界面卡片上亮出那颗提示音按钮，
     * 关着的一律收着、归零只响默认提示音。
     */
    fun soundEditable(): Boolean = if (builtIn == BuiltIn.NONE) true else soundEnabled


    /**
     * 内置倒计时的目标时间由系统动态计算：当日 → 次日 00:00:00，当月 → 次月 1 日 00:00:00，
     * 固定目标型（华都云境悦府 / GTA6）恒取预设时刻，跨过之后停在 0，不会自动滚动到下一周期。
     * @return 目标时间是否发生变化（跨天 / 跨月时为 true，调用方据此重建界面并复位提示音状态）
     */
    fun refreshBuiltInTarget(): Boolean {
        if (builtIn == BuiltIn.NONE) return false
        // 用户自己给内置项指定了时刻（builtInManual）：从这一刻起不再由系统滚动覆盖，
        // 但它的内置身份（builtIn 类型）保持不变——内置倒计时永远是内置倒计时。
        if (builtInManual) return false
        // 固定目标时间的内置项：直接取常量时刻
        val fixed = BuiltIn.fixedTargetMillis(builtIn)
        if (fixed != null) {
            // v1.0.0.123（versionCode 266）：老数据（如 v265 出厂名「元旦倒计时」）覆盖安装时
            // 目标尚未跳年，但名字仍缺年份 —— 补成「2027年元旦倒计时」并返回 true，
            // 触发主界面 / 悬浮窗落盘与同步；用户自己起的自定义名字绝不动。
            if (fixed == targetTime) {
                // v1.0.0.123（versionCode 271）：2027 节气档出厂名本来就带年份，
                // 恰好等于 autoYearTitle(builtIn) 的短名判定值；若这里无条件返回 true，
                // 每帧都会把同一个标题再赋一遍并报告「目标已变」，使主界面误判为持续刷新。
                // 只有新标题真的和当前标题不同才算变化。
                if (BuiltIn.isAutoYear(builtIn) &&
                    title.isNotBlank() && title == BuiltIn.autoYearTitle(builtIn)
                ) {
                    val titled = BuiltIn.autoYearTitle(builtIn, fixed)
                    if (titled != title) {
                        title = titled
                        return true
                    }
                }
                return false
            }
            val oldTarget = targetTime
            targetTime = fixed
            // v1.0.0.69 / v1.0.0.71 / v266：48 节气、除夕、春节初一、元旦归零跳到下一年时，
            // 标题和备注里的年份一起跟着新目标改（卡片、编辑页、悬浮窗都是同一份数据）。
            // 用户自己起的名字 / 写的备注不动：只有出厂名、默认备注
            // （或仍带着旧年份的那句）才换年份。
            if (BuiltIn.isAutoYear(builtIn)) {
                val oldYear = BuiltIn.autoYearOf(builtIn, oldTarget)
                val newYear = BuiltIn.autoYearOf(builtIn, fixed)
                val oldPrefix = "${oldYear}年"
                val newPrefix = "${newYear}年"
                val shortName = BuiltIn.autoYearTitle(builtIn)
                val yearTitle = BuiltIn.autoYearTitle(builtIn, fixed)
                title = when {
                    title.isBlank() || title == shortName -> yearTitle
                    title.startsWith(oldPrefix) -> newPrefix + title.removePrefix(oldPrefix)
                    else -> title
                }
                if (oldYear != newYear) {
                    val defaultRemark = BuiltIn.autoYearRemark(builtIn, oldTarget)
                    remark = when {
                        remark.isBlank() -> BuiltIn.autoYearRemark(builtIn, fixed)
                        remark.contains(oldPrefix) -> remark.replace(oldPrefix, newPrefix)
                        remark == defaultRemark ||
                            remark == BuiltIn.plainRemark(builtIn) -> BuiltIn.autoYearRemark(builtIn, fixed)
                        else -> remark
                    }
                }
            }
            return true
        }
        val cal = Calendar.getInstance()
        // v151：每 2~9 分钟 / 每 2~23 小时这两批新内置项，一律照「按 N 分钟边界向上取整」办，
        // 与每5分钟 / 每10分钟 / 每半小时 / 每小时之前那几档是一个路数（1 / 5 / 10 / 30 / 60 分
        // 这五档在下面 when 里各自写死了一套，这里一动它们，免得老逻辑回归）。
        val v151Step = BuiltIn.stepMinutes(builtIn)
        if (v151Step > 0 && v151Step != 1 && v151Step != 5 &&
            v151Step != 10 && v151Step != 30 && v151Step != 60
        ) {
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (v151Step % 60 == 0) {
                // 每 2~23 小时这一批（v153 修）：目标 = 从当天 00:00 起算的下一个 N 小时边界
                // 每2小时就是 02:00 / 04:00 / 06:00 …，每23小时就是当日 23:00 → 次日 22:00 → …
                // 以前这里拿「分钟数 0~59」去除以步长，商恒为 0，于是 2~23 小时全被压成
                // 「下一个整点」，跟每小时一模一样，等于没按每 N 小时滚。
                val passed = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
                val next = (passed / v151Step + 1) * v151Step  // 当天 00:00 起算的绝对分钟
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.add(Calendar.MINUTE, next)  // 进位跨天交给 Calendar 自己算
            } else {
                // 每 2~9 分钟这一批：目标 = 从当天 00:00 起算的下一个 N 分钟边界
                val m = cal.get(Calendar.MINUTE)
                var nm = (m / v151Step + 1) * v151Step
                if (nm >= 60) { nm = 0; cal.add(Calendar.HOUR_OF_DAY, 1) }
                cal.set(Calendar.MINUTE, nm)
            }
            val t = cal.timeInMillis
            if (t == targetTime) return false
            targetTime = t
            return true
        }
        when (builtIn) {
            BuiltIn.HOUR -> {
                // 本小时结束的那一刻：把分/秒/毫秒归零后 +1 小时 = 下一个整点 00:00。
                // 注意 HOUR 不能走下面那段「统一归零到 00:00:00」——那会把小时也清零。
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.add(Calendar.HOUR_OF_DAY, 1)
                val t = cal.timeInMillis
                if (t == targetTime) return false
                targetTime = t
                return true
            }
            BuiltIn.HALF_HOUR -> {
                // 本半小时结束的那一刻：分钟不到 30 就走到「本小时 30 分」，
                // 过了 30 分则归零分钟再进一小时，即「下一个整点」。
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                if (cal.get(Calendar.MINUTE) < 30) {
                    cal.set(Calendar.MINUTE, 30)
                } else {
                    cal.set(Calendar.MINUTE, 0)
                    cal.add(Calendar.HOUR_OF_DAY, 1)
                }
                val t = cal.timeInMillis
                if (t == targetTime) return false
                targetTime = t
                return true
            }
            BuiltIn.MINUTE -> {
                // 本分钟结束的那一刻：秒/毫秒归零后 +1 分钟 = 下一个整分 00 秒。
                // 与每小时同一路数：必须走这段单独分支，不能落进下面「统一归零到 00:00:00」。
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.add(Calendar.MINUTE, 1)
                val t = cal.timeInMillis
                if (t == targetTime) return false
                targetTime = t
                return true
            }
            BuiltIn.FIVE_MIN, BuiltIn.TEN_MIN -> {
                // 本 5 分钟（或 10 分钟）段结束的那一刻：秒/毫秒归零后跳到下一个 5 分（10 分）边界，
                // 边界分钟数为 60 时回绕到「下 0 分」，效果与每小时跳整点完全一致。
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                val step = if (builtIn == BuiltIn.FIVE_MIN) 5 else 10
                val m = cal.get(Calendar.MINUTE)
                var nm = (m / step + 1) * step
                if (nm >= 60) {
                    nm = 0
                    cal.add(Calendar.HOUR_OF_DAY, 1)
                }
                cal.set(Calendar.MINUTE, nm)
                val t = cal.timeInMillis
                if (t == targetTime) return false
                targetTime = t
                return true
            }
            BuiltIn.DAY -> {
                cal.add(Calendar.DAY_OF_MONTH, 1) // 次日
            }
            BuiltIn.MONTH -> {
                // 先回到 1 号再进一个月，避免 1/31 + 1 个月 这种溢出
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.add(Calendar.MONTH, 1)
            }
            BuiltIn.WEEK -> {
                // 以周一为一周的第一天：先定位到本周周一（可能是今天或过去某天），
                // 再 +7 天即为「下周一 00:00」，也就是本周结束的那一刻。
                // 不设 firstDayOfWeek 的话 Calendar 默认周日起算，周日当天会算出 8 天后。
                cal.firstDayOfWeek = Calendar.MONDAY
                cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                cal.add(Calendar.DAY_OF_MONTH, 7)
            }
            BuiltIn.YEAR -> {
                // 今年结束的那一刻：先把本年 1 月 1 日定位出来（时分秒先留着当前时刻好比较），
                // 已经过去就进到下一年；跨过之后落到「下一年 1 月 1 日 00:00:00」。
                // 与每小时那个路数一模一样：归零的那一帧系统自己把目标推到下一格，
                // 不会停在 0 上，一轮一轮自己往下转（跨年自动接上下一年）。
                cal.set(Calendar.MONTH, Calendar.JANUARY)
                cal.set(Calendar.DAY_OF_MONTH, 1)
                if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.YEAR, 1)
            }
            BuiltIn.DOUBLE_11 -> {
                // 双11（已退役，留作老数据识别）：目标定在「今年 11 月 11 日 00:00:00」。
                // ⚠️ 双12 自 203 起是固定目标，上面 fixedTargetMillis 分支已提前返回，不再走这里。
                // 与「每分钟倒计时」同款周期滚动 —— 归零那一帧系统自己把目标推到下一年的同一天，
                // 不会停在 0 上，一年一轮自己往下转。先把日子定到 1 号再换月份，
                // 免得今天是 31 号时 set(MONTH) 直接溢到下个月去；再归零时分秒后比较，
                // 避免「11 日当天 00:00 已过」却因为带着当前钟点而没接上下一年。
                val (m, d) = if (builtIn == BuiltIn.DOUBLE_11)
                    Calendar.NOVEMBER to 11 else Calendar.DECEMBER to 12
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.MONTH, m)
                cal.set(Calendar.DAY_OF_MONTH, d)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.YEAR, 1)
            }
            else -> return false
        }
        // 统一为 00:00:00：既与「今日/本月结束的那一刻」语义一致，
        // 也让内置倒计时与用户自建倒计时（选择器只能选到分钟）一样对齐到整分，
        // 从而保证列表里所有倒计时的「秒」位数完全相同。
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val newTarget = cal.timeInMillis
        if (newTarget == targetTime) return false
        targetTime = newTarget
        return true
    }

    /**
     * v163：走到 0 之后要不要自动重新起一轮（只有「是否循环」开着才走这儿）。
     *
     * 循环开着的那条倒计时归零之后，目标时刻被推回「现在 + 这一轮的时长」、
     * 「已归零 / 已响铃」那个标记同时复位 —— 于是它一轮一轮自己往下转，
     * 每一轮到点照样响提示音、照样出归零通知；循环关着（默认）的一条都不动，
     * 归零就停在 0，跟以前一模一样。
     * 内置项的目标时刻本来就是系统一格格往下跳的（每小时 / 当日 / 每周 …），
     * 这里基本不插手，只有华都云境悦府 / GTA6 这类「日子定死不动」的
     * 过了那一刻之后才会被推回未来重新倒数。
     *
     * @return 这一轮是不是刚刚重新起过（true = 目标时刻被推到了未来）
     */
    fun advanceLoop(now: Long): Boolean {
        if (!loop) return false
        if (targetTime > now) return false
        // 一轮从头走到尾的时长：老数据里没存过时先按 1 秒起，至少不会卡在 0 上不动
        targetTime = now + loopSpan.coerceAtLeast(1000L)
        finished = false      // 重新计时，这一轮到点照旧响铃
        return true
    }

    /**
     * v177：华都云境悦府购买正计时（内置正计时）的「暂停 / 开始」。
     * 暂停时记录墙钟瞬间并冻结显示；再次点击从冻结点继续——暂停期间流失的墙钟时间由
     * remainingText 用真实墙钟自然补齐，所以「暂停 3 分钟 → 开始」会正好多走 3 分钟。
     */
    fun pauseNow() {
        if (!paused) {
            paused = true
            pausedAt = System.currentTimeMillis()
        }
    }

    fun resumeNow() {
        if (paused) {
            paused = false
        }
    }

    fun togglePause() {
        if (paused) resumeNow() else pauseNow()
    }

    /**
     * 剩余时间文本（内置项会先刷新目标时间，跨天 / 跨月自动进入下一周期）。
     *
     * @param now 由调用方一次性取好的“当前时刻”。**同一帧刷新多个倒计时必须共用同一个 now**，
     *            否则各行各自取值、刚好跨越秒边界时会相差 1 秒，看起来像“没同步走秒”。
     */
    /**
     * 系统此刻应为该内置项生成的目标时间（**不修改自身字段**）。
     * 编辑页用它作为「用户有没有改动过时间」的基准：内置项的 targetTime 可能是上一次
     * 刷新留下的旧值（例如昨天的次日零点），直接拿它比对会误判。
     */
    fun currentBuiltInTarget(): Long {
        if (builtIn == BuiltIn.NONE) return targetTime
        BuiltIn.fixedTargetMillis(builtIn)?.let { return it }
        val saved = targetTime
        refreshBuiltInTarget()
        val t = targetTime
        targetTime = saved
        return t
    }

    /**
     * 本条目此刻应该显示的备注文本。
     *
     * v1.0.0.123（versionCode 260）：新建 / 编辑内置倒计时若备注留空，自动落一句
     * 「将于 yyyy年MM月dd日 HH:mm:ss 结束」，此后每次显示都按当前目标时刻实时重算，
     * 年月日时分秒全都在里面；用户手写备注则原样保留。
     *
     * 滚动型内置项（每小时 / 当日 / 每周 / 当月）的备注**随目标时间同步变化**，
     * 跨整点自动变成「距离18点整结束」、跨天变成「距离10月3日0点整结束」，
     * 而不是一直停在建立时那句静态文案；
     * 固定目标型（华都 / GTA6）与自建项沿用原备注。
     */
    fun remarkText(use24Hour: Boolean): String {
        if (!isBuiltIn()) return remark
        // v1.0.0.123（versionCode 260）：新建 / 编辑内置倒计时支持「按目标年月日时分秒动态显示」的备注，
        // 文案风格与其它倒计时（计时器）的备注完全一致，列表「备注： 」/ 悬浮窗「备注: 」/ 锁屏通知三处通用。
        // 判定条件：用户自己指定了目标时刻（builtInManual），或这条的备注是自动目标备注（留空保存时自动写入）。
        // 用户手写过自己的备注（非空且不是自动备注）则原样显示，不被动态文案盖掉。
        if (builtInManual || isAutoTargetRemark(remark)) {
            val typed = remark.trim()
            return if (typed.isEmpty() || isAutoTargetRemark(typed)) targetTimeRemark(targetTime)
                   else remark
        }
        if (targetTime <= 0) return remark
        val cal = Calendar.getInstance().apply { timeInMillis = targetTime }
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val midnight = TimeFormatPref.clockText(0, use24Hour)   // 「0点整」/「凌晨12点整」
        return when (builtIn) {
            BuiltIn.HOUR ->
                "距离${TimeFormatPref.clockText(cal.get(Calendar.HOUR_OF_DAY), use24Hour)}结束"
            BuiltIn.HALF_HOUR -> {
                val h = cal.get(Calendar.HOUR_OF_DAY)
                if (cal.get(Calendar.MINUTE) == 0) {
                    "距离${TimeFormatPref.clockText(h, use24Hour)}结束"
                } else {
                    // 「17点整」去掉「整」字再补个「半」：距离 17 点半结束（与每小时那句同一路数）
                    val half = TimeFormatPref.clockText(h, use24Hour).replace("点整", "点")
                    "距离${half}半结束"
                }
            }
            BuiltIn.MINUTE -> {
                val h = cal.get(Calendar.HOUR_OF_DAY)
                val mm = cal.get(Calendar.MINUTE)
                if (mm == 0) "距离${TimeFormatPref.clockText(h, use24Hour)}结束"
                else "距离${h}点${String.format("%02d", mm)}分结束"
            }
            // v151：每 2~9 分钟这一批（不足 1 小时，边界落在整分上）备注同「每5分钟」那句；
            // 每 2~23 小时这一批（边界恒为整点）备注同「每小时」那句
            in BuiltIn.MIN_2..BuiltIn.MIN_9 -> {
                val h = cal.get(Calendar.HOUR_OF_DAY)
                val mm = cal.get(Calendar.MINUTE)
                if (mm == 0) "距离${TimeFormatPref.clockText(h, use24Hour)}结束"
                else "距离${h}点${String.format("%02d", mm)}分结束"
            }
            in BuiltIn.HOUR_2..BuiltIn.HOUR_23 ->
                "距离${TimeFormatPref.clockText(cal.get(Calendar.HOUR_OF_DAY), use24Hour)}结束"
            BuiltIn.FIVE_MIN, BuiltIn.TEN_MIN -> {
                // 「距离18点05分结束」（5 分档）、「距离18点20分结束」（10 分档）；
                // 正好落在整点时退成跟每小时同一句「距离18点整结束」
                val h = cal.get(Calendar.HOUR_OF_DAY)
                val mm = cal.get(Calendar.MINUTE)
                if (mm == 0) "距离${TimeFormatPref.clockText(h, use24Hour)}结束"
                else "距离${h}点${String.format("%02d", mm)}分结束"
            }
            BuiltIn.DAY -> "距离${month}月${day}日${midnight}结束"
            BuiltIn.WEEK -> "距离${month}月${day}日${midnight}结束"
            // v1.0.0.108：目标是周三 20:00，按用户偏好的 12/24 小时制显示钟点
            BuiltIn.WEDNESDAY_20 ->
                "距离${month}月${day}日${TimeFormatPref.clockText(20, use24Hour)}结束"
            BuiltIn.MONTH -> "距离${month}月1日${midnight}结束"
            BuiltIn.YEAR, BuiltIn.DOUBLE_11, BuiltIn.DOUBLE_12 ->
                "距离${month}月${day}日${midnight}结束"
            in BuiltIn.JIEQI_2026_FIRST..BuiltIn.JIEQI_2027_LAST ->
                // v1.0.0.67（207）：归零跳年后备注跟着目标年份/时刻一起变，不固定在出厂那年
                BuiltIn.jieqiRemark(builtIn, targetTime)
            BuiltIn.CHUXI, BuiltIn.SPRING_FESTIVAL ->
                // v1.0.0.67（208）：农历新年两档归零跳年后备注跟着目标年份一起变
                BuiltIn.lunarNewYearRemark(builtIn, targetTime)
            BuiltIn.NEW_YEAR_DAY ->
                // v265：元旦与除夕同款，归零跳年后备注跟着目标年份一起变
                BuiltIn.newYearDayRemark(targetTime)
            else -> remark
        }
    }

    fun remainingText(now: Long = AlignedClock.now()): String {
        refreshBuiltInTarget()
        // 内置项的「标准模式」含义按类型定制（见 effectiveMode），所以必须把 builtIn 一起传下去
        // v177：正计时（华都云境悦府购买）在「已暂停」时冻结在暂停那一刻；运行时取真实墙钟（毫秒模式也要真毫秒）
        val effNow = when {
            builtIn == BuiltIn.HUADU_BUY && paused -> pausedAt
            builtIn == BuiltIn.HUADU_BUY -> System.currentTimeMillis()
            else -> now
        }
        return CountdownFormatter.remaining(targetTime, displayMode, effNow, builtIn)
    }
}


/**
 * 距离下一个「整秒」时刻还剩多少毫秒（结果恒在 16..1015ms）。
 *
 * 主界面与悬浮窗都按这个延时刷新，而不是固定 1000ms：
 * - 刷新点固定落在整秒之后 15ms，所有条目都在同一瞬间跳秒，且不会出现固定周期的累积漂移；
 * - 15ms 余量避免正好卡在整秒边界上、因时钟抖动取到“上一秒”的值。
 */
fun millisToNextSecond(now: Long = System.currentTimeMillis()): Long {
    return 1000L - (now % 1000L) + 15L
}

/**
 * 显示模式名称与倒计时段文本生成（移植自桌面版 TimerData，并补齐安卓所需的全部模式）。
 */
object CountdownFormatter {

    /** 模式号常量：MODE_NAMES 的索引即值，只能在末尾追加。 */
    const val MODE_STANDARD = 0
    const val MODE_HOUR = 1     // 小时模式：恒显示「N时」（当日倒计时最多 24 小时，有意义）
    const val MODE_MINUTE = 2
    const val MODE_SECOND = 3
    const val MODE_DAY = 4      // 天数模式：当日倒计时永远 0 天，对它已下线
    const val MODE_HMS = 5      // 时分秒模式
    const val MODE_DAY_HMS = 6  // 天时分秒模式：前面那截恒 0 天，短周期内置项用不上
    const val MODE_DAY_HM = 7   // 天时分模式：同「天时分秒模式」
    const val MODE_MINUTE_SECOND = 8  // 分秒模式：xx分xx秒（隐藏恒 0 的「时」那截）
    const val MODE_WEEK = 9           // v160 周模式：xx周（只数还剩几个整周）
    const val MODE_WEEK_DAY_HMS = 10  // v160 周天时分秒模式：xx周xx天xx时xx分xx秒
    const val MODE_MILLIS = 11        // v171 毫秒模式：xx毫秒（整段剩余时间的毫秒数）

    val MODE_NAMES = arrayOf(
        "标准模式",     // 0  内置=x年x月x日x时x分x秒 / 普通=xx周xx天xx时xx分xx秒（零值单位不显示）
        "小时模式",     // 1  xx时
        "分钟模式",     // 2  xx分
        "秒模式",       // 3  xx秒
        "天数模式",     // 4  xx天
        "时分秒模式",   // 5  xx时xx分xx秒
        "天时分秒模式", // 6  xx天xx时xx分xx秒
        "天时分模式",   // 7  xx天xx时xx分
        "分秒模式",    // 8  xx分xx秒
        "周模式",           // 9  xx周
        "周天时分秒模式",    // 10 xx周xx天xx时xx分xx秒
        "毫秒模式",          // 11 xx毫秒
    )

    /**
     * 把「3天5时20分8秒」拆成（前缀, 最后一位数字, 后缀）。
     * 为了让跳秒动画只作用在最后一位数字上：找到文本中最后一个数字字符，
     * 它前面的内容归前缀、它本身单独一段、后面的单位字样归后缀。
     * 找不到数字时整体归入前缀（后两段为空）。
     */
    fun splitLastDigit(text: String): Triple<String, String, String> {
        for (i in text.length - 1 downTo 0) {
            if (text[i] in '0'..'9') {
                return Triple(text.substring(0, i), text.substring(i, i + 1), text.substring(i + 1))
            }
        }
        return Triple(text, "", "")
    }

    /**
     * 模式号合法化：模式号越界（例如老数据里剩下的非法号）统一回退到 0（标准模式）。
     * v160 起 9 = 周模式、10 = 周天时分秒模式，都是新档，没有再往下线的模式号了。
     */
    fun normalizeMode(mode: Int): Int = if (mode in MODE_NAMES.indices) mode else 0

    fun modeName(mode: Int, builtIn: Int = BuiltIn.NONE): String =
        MODE_NAMES[normalizeMode(mode).coerceIn(0, MODE_NAMES.size - 1)]

    /**
     * v1.0.0.123（versionCode 258）：内置倒计时的显示模式不再按周期重映射 ——
     * 标准模式（0）在内置项上渲染为「x年x月x日x时x分x秒」（见 remaining() / yearMonthDayHms()），
     * 其余 11 档也全部按各自名字原样渲染，任意一个单位为 0 就不显示该单位。
     * 编辑页、主界面模式弹窗、悬浮窗模式循环三处统一列出全部 12 档，所见即所得。
     */
    fun effectiveMode(mode: Int, builtIn: Int): Int = normalizeMode(mode)

    /**
     * v1.0.0.123（versionCode 258）：全部 12 种显示格式对内置倒计时与普通倒计时一律全开，
     * 不再按周期长短砍档位，也不再按 effectiveMode 去重 ——
     * 编辑页「显示模式」下拉框、主界面模式弹窗、悬浮窗模式循环三处清单完全一致。
     * 零值单位一律不显示（见 remaining()），所以短周期内置项也不会摆出「0周 / 0天 / 0时」。
     */
    fun availableModes(builtIn: Int): List<Int> = MODE_NAMES.indices.toList()

    /** 该条目可选模式的名称（编辑页下拉框用）。 */
    fun modeNames(builtIn: Int): Array<String> =
        availableModes(builtIn).map { MODE_NAMES[it] }.toTypedArray()

    /**
     * 全部显示模式的名称（v164：编辑页「内置倒计时」那颗下拉框整份列出，第几格就是几号模式）。
     * 这些档位落到屏幕上照样走 effectiveMode 那套映射，「周模式」这种短周期用不上的
     * 只是被系统按这条自己的格式渲染，不会摆出个干巴巴的「0周」。
     */
    fun allModeNames(): Array<String> = MODE_NAMES

    /** v172：这条倒计时当前是否正以「毫秒模式」显示（含内置档 effectiveMode 映射后的结果）。 */
    fun isMillisMode(mode: Int, builtIn: Int): Boolean = effectiveMode(mode, builtIn) == MODE_MILLIS

    /** 全部模式里第 index 格对应的模式号（越界贴边）。v164：内置档下拉框摆整份时用，格号即模式号。 */
    fun rawModeAt(index: Int): Int = index.coerceIn(0, MODE_NAMES.size - 1)

    /** 模式号在可选列表中的位置（编辑页下拉框用）；不在列表里时退回第 0 项。 */
    fun modeIndex(mode: Int, builtIn: Int): Int {
        val i = availableModes(builtIn).indexOf(normalizeMode(mode))
        return if (i >= 0) i else 0
    }

    /**
     * 这条倒计时还剩「两种以上」可以切的显示模式吗。
     * 只剩一种时，卡片上的模式按钮、悬浮窗抽屉里
     * 那两颗「上一个 / 下一个显示模式」、以及编辑页的模式下拉框都要收起来，
     * 免得点一下切不动还白占地方。
     */
    fun hasModeSwitch(builtIn: Int): Boolean = availableModes(builtIn).size > 1

    /** 把下拉框选中位置还原成模式号。 */
    fun modeAt(index: Int, builtIn: Int): Int {
        val list = availableModes(builtIn)
        return list[index.coerceIn(0, list.size - 1)]
    }

    fun remaining(
        targetTime: Long,
        mode: Int,
        now: Long = System.currentTimeMillis(),
        builtIn: Int = BuiltIn.NONE
    ): String {
        // 关键：目标时间与当前时刻都对齐到「整秒」再相减。
        // 若直接用 (targetTime - now) / 1000，各条目目标时间的毫秒尾数不同（历史数据常见，
        // 例如 .237 / .881 / .512），同一瞬间算出的秒数会彼此错开 1 秒，且每个条目都在
        // 各自不同的时刻跳秒——表现为「有的 29 秒、有的 30 秒、有的 31 秒」。
        // 对齐整秒后，所有倒计时都在墙上时钟过整秒的同一瞬间一起跳秒。
        // v177：正计时（华都云境悦府购买）方向相反——算「自起点至今已过去多久」，且暂停时冻结在暂停那一刻
        val up = BuiltIn.isCountUp(builtIn)
        var s = if (up) {
            val e = Math.floorDiv(now, 1000L) - Math.floorDiv(targetTime, 1000L)
            if (e < 0) 0 else e
        } else {
            val d = Math.floorDiv(targetTime, 1000L) - Math.floorDiv(now, 1000L)
            if (d < 0) 0 else d
        }
        val eff = effectiveMode(mode, builtIn)
        // v1.0.0.123（versionCode 258）：内置倒计时的「标准模式」按真实日历拆成
        // x年x月x日x时x分x秒，任意一个单位为 0 就不显示它；普通倒计时仍按「周天时分秒」。
        if (eff == MODE_STANDARD && builtIn != BuiltIn.NONE) {
            return yearMonthDayHms(targetTime, now, s, up)
        }
        // v1.0.0.123（versionCode 261）：全部 12 种显示模式一律「零值单位不显示」——
        // 复合模式里为 0 的单位直接省掉；单单位模式（时 / 分 / 秒 / 天 / 周 / 毫秒）
        // 该单位为 0 时整条不显示（留空），全部归零时也不再回退成「0秒」。
        // 内置与普通倒计时、新建与修改全部同一套口径。
        return when (eff) {
            0 -> weekDayHms(s)
            1 -> omitZeroUnits(listOf(s / 3600 to "时"))
            2 -> omitZeroUnits(listOf(s / 60 to "分"))
            3 -> omitZeroUnits(listOf(s to "秒"))
            4 -> omitZeroUnits(listOf(s / 86400 to "天"))
            5 -> hms(s)
            6 -> dayHms(s)
            7 -> dayHm(s)
            8 -> ms(s)
            9 -> week(s)
            10 -> weekDayHms(s)
            // v172：毫秒模式必须「真·毫秒」—— 主时钟是整秒对齐的，用它会把尾数抹平，
            // 显示成 185000 这种「秒×1000」的假毫秒；这里直接取当前真实时刻算剩余毫秒数。
            11 -> omitZeroUnits(listOf(
                (if (up) (now - targetTime).coerceAtLeast(0L)
                 else (targetTime - System.currentTimeMillis()).coerceAtLeast(0L)) to "毫秒"
            ))
            else -> weekDayHms(s)
        }
    }

    /**
     * 把若干（数值, 单位）拼成文本：数值为 0 的单位一律不显示；
     * 全部为 0 时整条不显示（返回空串），不再回退成「0秒」。
     */
    private fun omitZeroUnits(parts: List<Pair<Long, String>>): String {
        val sb = StringBuilder()
        for ((value, unit) in parts) {
            if (value > 0L) sb.append(value).append(unit)
        }
        return sb.toString()
    }

    /**
     * v1.0.0.123（versionCode 258）：内置倒计时「标准模式」= x年x月x日x时x分x秒，
     * 任意一个单位为 0 就不显示该单位（如 3日5时8秒 / 20分30秒 / 30秒）。
     * 年 / 月 / 日按真实日历推算（跨闰年、大小月都准）；不足一天时走整秒算术快路径。
     */
    private fun yearMonthDayHms(targetTime: Long, now: Long, s: Long, up: Boolean): String {
        if (s < 86400L) {
            val hh = s / 3600
            val mm = (s % 3600) / 60
            val ss = s % 60
            return omitZeroUnits(listOf(hh to "时", mm to "分", ss to "秒"))
        }
        val fromSec = Math.floorDiv(if (up) targetTime else now, 1000L)
        val endMillis = fromSec * 1000L + s * 1000L
        val cursor = Calendar.getInstance().apply { timeInMillis = fromSec * 1000L }
        var years = 0L
        while (true) {
            val next = (cursor.clone() as Calendar).apply { add(Calendar.YEAR, 1) }
            if (next.timeInMillis <= endMillis) {
                cursor.timeInMillis = next.timeInMillis
                years++
            } else break
        }
        var months = 0L
        while (true) {
            val next = (cursor.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
            if (next.timeInMillis <= endMillis) {
                cursor.timeInMillis = next.timeInMillis
                months++
            } else break
        }
        var days = 0L
        while (true) {
            val next = (cursor.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
            if (next.timeInMillis <= endMillis) {
                cursor.timeInMillis = next.timeInMillis
                days++
            } else break
        }
        val rest = (endMillis - cursor.timeInMillis) / 1000L
        val hh = rest / 3600
        val mm = (rest % 3600) / 60
        val ss = rest % 60
        return omitZeroUnits(listOf(
            years to "年", months to "月", days to "日",
            hh to "时", mm to "分", ss to "秒"
        ))
    }

    /** v160：周模式只看还剩几个整周，天那截（<7天）不摆；不足一周单位为 0，整条不显示。 */
    private fun week(s: Long): String = omitZeroUnits(listOf(s / (7L * 24 * 3600) to "周"))

    private fun weekDayHms(s: Long): String {
        val weekSec = 7L * 24 * 3600
        val wks = s / weekSec
        val rem = s % weekSec
        val dd = rem / 86400
        val rem2 = rem % 86400
        val hh = rem2 / 3600
        val mm = (rem2 % 3600) / 60
        val ss = rem2 % 60
        return omitZeroUnits(listOf(wks to "周", dd to "天", hh to "时", mm to "分", ss to "秒"))
    }

    private fun hms(s: Long): String {
        val hh = s / 3600
        val mm = (s % 3600) / 60
        val ss = s % 60
        return omitZeroUnits(listOf(hh to "时", mm to "分", ss to "秒"))
    }

    private fun dayHms(s: Long): String {
        val dd = s / 86400
        val rem = s % 86400
        val hh = rem / 3600
        val mm = (rem % 3600) / 60
        val ss = rem % 60
        return omitZeroUnits(listOf(dd to "天", hh to "时", mm to "分", ss to "秒"))
    }

    private fun ms(s: Long): String {
        val mm = s / 60
        val ss = s % 60
        return omitZeroUnits(listOf(mm to "分", ss to "秒"))
    }

    private fun dayHm(s: Long): String {
        val dd = s / 86400
        val rem = s % 86400
        val hh = rem / 3600
        val mm = (rem % 3600) / 60
        return omitZeroUnits(listOf(dd to "天", hh to "时", mm to "分"))
    }

}
