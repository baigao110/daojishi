package com.baigao.countdown

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/**
 * 吃药提醒的闹钟接收器（纯框架实现）。
 *
 * 三个动作：
 * - ACTION_ALARM：到点了 —— 交给 MedicineReminder.onAlarm()：先把下一次闹钟排上（多路冗余），
 *   再按需发通知（同一天同一剂只会发一次，重复闹钟 / 巡检 / 每小时守护都不会重复打扰）；
 * - ACTION_TAKEN：通知上的「已吃药」—— 记下今天并收起通知；
 * - ACTION_REVIVE：划掉卡片 / 服务被销毁时排下的「复活闹钟」响了 —— 重挂全部闹钟，
 *   并尝试把守护前台服务重新拉起来，让提醒链路在退出 App 后仍能自己接上；
 * - ACTION_STATUS_DISMISSED：用户手动划掉「每日吃药提醒 · 已开启」状态通知 ——
 *   把常驻开关关掉，之后任何后台自愈都不会再把这条通知贴回来；
 * - ACTION_GUARD_DISMISSED：用户划掉 / 点「关闭守护」关掉「吃药提醒守护中」——
 *   只静音当天并立刻撤掉守护通知，次日有新的吃药需求时自动恢复；
 * - ACTION_MIDNIGHT_CANCEL：v1.0.0.118 零点闹钟 ——
 *   只收掉昨天的「今日未吃药」常驻提醒，短暂抑制后由后续自愈按新的一天重贴。
 */
class MedicineAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            MedicineReminder.ACTION_GUARD_DISMISSED -> {
                try {
                    MedicineReminder.onGuardDismissed(context)
                } catch (e: Throwable) {
                    android.util.Log.w("MedicineAlarm", "guard dismiss: ${e.message}")
                }
            }
            MedicineReminder.ACTION_STATUS_DISMISSED -> {
                try {
                    MedicineReminder.onStatusDismissed(context)
                } catch (e: Throwable) {
                    android.util.Log.w("MedicineAlarm", "status dismiss: ${e.message}")
                }
            }
            MedicineReminder.ACTION_MIDNIGHT_CANCEL -> {
                try {
                    MedicineReminder.onMidnight(context)
                } catch (e: Throwable) {
                    android.util.Log.w("MedicineAlarm", "midnight: ${e.message}")
                }
            }
            MedicineReminder.ACTION_TAKEN -> {
                MedicineReminder.setTaken(context, true)
                MedicineReminder.cancelNotification(context)
                try {
                    Toast.makeText(context, "已经记下今天吃药啦", Toast.LENGTH_SHORT).show()
                } catch (e: Throwable) {
                    // 部分 ROM 不允许后台弹 Toast，忽略
                }
            }
            MedicineReminder.ACTION_REVIVE -> {
                try {
                    MedicineReminder.onRevive(context)
                } catch (e: Throwable) {
                    android.util.Log.w("MedicineAlarm", "revive: ${e.message}")
                }
                // v200：复活广播同时把「每 X 提醒一次」接回来（吃药提醒关着时
                // MedicineReminder.onRevive 会直接 return，不能让拿药提醒被它带过去）。
                try {
                    PickupReminder.sync(context)
                } catch (e: Throwable) {
                    android.util.Log.w("MedicineAlarm", "pickup revive: ${e.message}")
                }
            }
            else -> {
                try {
                    MedicineReminder.onAlarm(context)
                } catch (e: Throwable) {
                    android.util.Log.w("MedicineAlarm", "alarm: ${e.message}")
                }
            }
        }
    }
}
