package com.baigao.countdown

import android.content.Context

/**
 * v1.0.0.125：新手指引的触发判定。
 *
 * 「重装 / 覆盖安装启动新手指引」用版本号做记号：记下上次演示过的版本号，
 * 只要当前版本比记号新（全新安装记号缺省 -1、覆盖升级版本号变大），就自动演示一次；
 * 同一版本反复打开 App 不再打扰。「关于」页的「新手指引」按钮任何时候都能手动重看。
 *
 * 与 DisclaimerManager 同一套思路，但两者各自独立记版本，互不干扰。
 */
object GuideManager {
    private const val PREF = "new_user_guide"
    private const val KEY_SHOWN_VERSION = "shown_version_code"

    /** 本次启动是否应自动演示：首次安装或覆盖升级到一个没演示过的版本。 */
    fun shouldShowOnLaunch(ctx: Context): Boolean {
        val cur = UpdateManager.currentVersionNum(ctx)
        val shown = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getInt(KEY_SHOWN_VERSION, -1)
        return shown < cur
    }

    /** 记下当前版本已演示过，之后同版本不再自动弹。 */
    fun markShown(ctx: Context) {
        val cur = UpdateManager.currentVersionNum(ctx)
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putInt(KEY_SHOWN_VERSION, cur).apply()
    }

    /** 启动后按需自动演示一次（演示即记录，避免重复打扰）。 */
    fun showOnLaunchIfNeeded(ctx: Context) {
        if (shouldShowOnLaunch(ctx)) {
            markShown(ctx)
            GuideActivity.start(ctx)
        }
    }
}
