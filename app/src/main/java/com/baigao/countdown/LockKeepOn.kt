package com.baigao.countdown

import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * 「锁屏通知常亮」开关：只要锁屏倒计时通知还挂在通知栏 / 锁屏上，屏幕就一直亮着。
 *
 * 规则：
 * - 开关打开 → 屏幕一直亮着，锁屏界面上也能一直瞄那个倒计时；
 * - 开关关闭 → 立刻撤掉常亮，熄屏时间交还给手机系统设置。
 *
 * 早期单独靠悬浮窗 Flag / 后台唤醒锁都不可靠：前者只在窗口可见时有效、应用退到后台
 * 系统会照常熄屏；后者在 Android 12+ 的普通后台进程里会被降权。现在唤醒锁由
 * **前台服务**持有，配合未锁屏时的透明小窗，不再需要任何 Activity 挂在锁屏上。
 *
 * v1.0.0.112 起不再拉起 [LockKeepActivity]：哪怕缩成 1dp，只要带 `showWhenLocked`
 * 挂在锁屏上，部分国产 ROM 仍会打断 Keyguard 绘制，点亮后只剩状态栏一片黑。
 * 现在只保留两路不碰锁屏的常亮手段：
 * - 前台服务持有的屏幕级唤醒锁（SCREEN_BRIGHT_WAKE_LOCK + ACQUIRE_CAUSES_WAKEUP）；
 * - 未锁屏时的透明小窗（FLAG_KEEP_SCREEN_ON）。
 *
 * [LockKeepActivity] 仅作为历史兼容保留，正常情况下永远不会在锁屏上启动。
 *
 * 触发时机：服务每秒 tick、兜底闹钟每 10 秒、以及屏幕点亮 / 解锁广播（见 LockScreenRefreshReceiver）。
 */
object LockKeepOn {

    private const val PREF = "app_settings"
    /** 锁屏通知常亮开关（默认开：装好即用，想省电随手关掉就行）。 */
    private const val KEY_ON = "lockscreen_keep_on"
    private const val TAG = "LockKeepOn"

    /** 常亮小窗（未锁屏时的补充保险）。 */
    @Volatile
    private var keepView: View? = null
    @Volatile
    private var windowOn = false
    @Volatile
    private var retryAt = 0L
    @Volatile
    private var wakeLock: PowerManager.WakeLock? = null
    /** 屏幕级唤醒锁是否已到手（给界面显示状态用）。 */
    @Volatile
    private var holding = false
    /** 常亮页是不是正开着（由 [LockKeepActivity] 自己同步）。 */
    @Volatile
    private var activityOn = false
    /** 拉常亮页失败的下次重试时刻（后台启动被系统拦下时别每秒狂试）。 */
    @Volatile
    private var activityRetryAt = 0L
    /** 用户碰过锁屏（想解锁）→ 这一轮先别接管，等他解完锁 / 屏幕重新点亮再说。 */
    @Volatile
    private var backedOff = false

    // ---------------- 开关 ----------------

    fun isOn(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)

    fun setOn(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ON, on).apply()
        if (on) backedOff = false else detach(ctx)
    }

    /** 该不该把屏幕按住：开关开 + 锁屏通知开 + 通知栏里确实还挂着锁屏倒计时。 */
    fun shouldHold(ctx: Context): Boolean =
        isOn(ctx) && LockScreenClock.isOn(ctx) && LockScreenClock.activeCount() > 0

    /** 系统现在是不是处在锁屏状态。 */
    fun isKeyguardShowing(ctx: Context): Boolean = try {
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        km.isKeyguardLocked
    } catch (_: Throwable) {
        false
    }

    // ---------------- 按住屏幕 ----------------

    /**
     * 按当前状态决定屏幕要不要保持亮着。服务每秒调一次，兜底闹钟与屏幕广播也会调。
     * **不看屏幕当前亮不亮**：条件满足就一直持有，锁屏界面才不会到点熄掉。
     */
    fun apply(ctx: Context) {
        if (!shouldHold(ctx)) {
            detach(ctx)
            return
        }
        // 前台服务唤醒锁可能被系统省电策略收走；每次 apply 都核一下，掉了就立刻补上。
        if (!holding || wakeLock?.isHeld != true) {
            holding = true
            acquireWakeLock(ctx)
        }
        // 保险一：未锁屏时挂个透明小窗（锁屏时系统不让挂，挂不上就 5 秒后再试）
        if (!windowOn && canOverlay(ctx) && System.currentTimeMillis() >= retryAt) {
            windowOn = tryAddWindow(ctx)
            if (!windowOn) retryAt = System.currentTimeMillis() + 5_000
        }
        // v1.0.0.112：不再在锁屏上拉起常亮 Activity。哪怕 1dp + 全透明，
        // showWhenLocked 仍会让部分 ROM 的 Keyguard 不绘制（点亮后只剩状态栏黑屏）。
        // 常亮改由前台服务的唤醒锁 + 上面的透明小窗承担；锁屏界面完全不碰。
    }

    /** 关开关 / 通知收掉 / 服务停掉时调用：把「按着屏幕」的效果全部撤掉。 */
    fun detach(ctx: Context) {
        holding = false
        windowOn = false
        retryAt = 0
        activityRetryAt = 0
        backedOff = false
        releaseWakeLock()
        try {
            val v = keepView ?: return
            keepView = null
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeView(v)
        } catch (e: Throwable) {
            Log.w(TAG, "detach: ${e.message}")
        }
    }

    /** 当前常亮有没有真的接上（唤醒锁在手或常亮页开着，给界面显示状态用）。 */
    fun isHolding(): Boolean = holding || activityOn

    /** 常亮页是否正挂在锁屏上（界面状态里最想看到的那个「已接上」）。 */
    fun isActivityOn(): Boolean = activityOn

    // ---------------- 常亮页的生命周期回调 ----------------

    internal fun onActivityShown() {
        activityOn = true
        activityRetryAt = 0
    }

    internal fun onActivityGone() {
        activityOn = false
    }

    /** 用户碰了锁屏（要解锁 / 要拉通知栏）→ 退开一轮，别挡着人家。 */
    internal fun onUserTouched() {
        backedOff = true
    }

    /** 解锁了 / 屏幕重新点亮 → 解除退避，下次锁屏还能接着接管。 */
    internal fun onUserPresent() {
        backedOff = false
    }

    /** v1.0.0.112 起永久停用：锁屏上绝不再起 Activity，避免 ROM 打断 Keyguard 绘制。 */
    @Suppress("UNUSED_PARAMETER")
    private fun ensureActivity(ctx: Context) {
        activityRetryAt = System.currentTimeMillis() + 3_000
    }

    private fun canOverlay(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            Settings.canDrawOverlays(ctx) else true

    private fun isScreenOn(ctx: Context): Boolean = try {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isInteractive
    } catch (_: Throwable) {
        true
    }

    /** 挂一个 1dp 的透明小窗到右下角，只为了挂上 FLAG_KEEP_SCREEN_ON（未锁屏时才挂得上）。 */
    private fun tryAddWindow(ctx: Context): Boolean = try {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val v = View(ctx)
        val lp = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSPARENT
        ).apply {
            gravity = Gravity.END or Gravity.BOTTOM
            alpha = 0f
        }
        wm.addView(v, lp)
        keepView = v
        true
    } catch (e: Throwable) {
        Log.w(TAG, "attach: ${e.message}")
        false
    }

    /**
     * 屏幕级唤醒锁：把屏幕按在亮着的状态，锁屏界面也有效；
     * ACQUIRE_CAUSES_WAKEUP 让接上的一瞬间顺便把屏幕点亮（Android 12+ 对后台锁定有降权，算保险）。
     */
    @Suppress("DEPRECATION")
    private fun acquireWakeLock(ctx: Context) = try {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, TAG
        )
        wl.setReferenceCounted(false)
        wl.acquire()
        wakeLock = wl
    } catch (e: Throwable) {
        Log.w(TAG, "wakeLock: ${e.message}")
    }

    private fun releaseWakeLock() = try {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    } catch (_: Throwable) {
        // 撤不掉就算了，别卡住界面
    }
}
