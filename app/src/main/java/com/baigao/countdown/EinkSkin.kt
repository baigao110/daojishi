package com.baigao.countdown

import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * 墨水屏（PA6Q464 / 汉王 Clear6 Turbo）黑白皮肤。
 *
 * 只给 eink flavor 生效（BuildConfig.FLAVOR == "eink"），主版完全不受影响。
 * 电子纸只有 256 级灰阶、刷新慢，液态玻璃渐变、光斑动画和青色强调色在屏幕上
 * 既费电又糊成一片灰。这里做三件事：
 * 1. 把动态设置的文字颜色统一压成纯黑（代码里 Color.parseColor 改不动的地方）；
 * 2. 隐藏 GlassBackdrop 这类 Canvas 动画背景；
 * 3. 把透明色块收成透明、实色块收成纯白，保证黑白高对比。
 *
 * 用 350ms 轮询重新贴一次，是因为倒计时数字、列表项、悬浮窗文字会在代码里
 * 反复 setTextColor；只在 onCreate 贴一次会被后续刷新覆盖掉。
 */
object EinkSkin {
    val ENABLED: Boolean = BuildConfig.FLAVOR == "eink"

    private val handler = Handler(Looper.getMainLooper())
    private val roots = ArrayList<WeakReference<View>>()
    private var installed = false

    private val repaint = object : Runnable {
        override fun run() {
            if (!ENABLED) return
            val snapshot: List<WeakReference<View>>
            synchronized(roots) {
                snapshot = roots.toList()
                roots.removeAll { it.get() == null }
            }
            for (ref in snapshot) {
                val root = ref.get() ?: continue
                try {
                    apply(root)
                } catch (_: Throwable) {
                    // 视图正在销毁时忽略，下一轮会清掉弱引用
                }
            }
            handler.postDelayed(this, 350L)
        }
    }

    /** 在 Application.onCreate 里装一次；主版 flavor 直接返回，不产生任何开销。 */
    fun install(app: Application) {
        if (!ENABLED || installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                activity.window.decorView.post { register(activity.window.decorView) }
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        handler.postDelayed(repaint, 300L)
    }

    /** 悬浮窗不是 Activity，加入同一套轮询即可。 */
    fun register(view: View) {
        if (!ENABLED) return
        synchronized(roots) {
            if (roots.any { it.get() === view }) return
            roots.add(WeakReference(view))
        }
    }

    fun apply(root: View) {
        if (!ENABLED) return
        walk(root)
    }

    private fun walk(view: View) {
        // Canvas 光斑背景：电子纸上只会留残影，直接隐藏
        if (view.javaClass.simpleName == "GlassBackdrop") {
            view.visibility = View.GONE
            return
        }

        (view.background as? ColorDrawable)?.let { bg ->
            when {
                bg.alpha <= 0 -> view.setBackgroundColor(Color.TRANSPARENT)
                bg.alpha < 250 -> view.setBackgroundColor(Color.TRANSPARENT)
                else -> view.setBackgroundColor(Color.WHITE)
            }
        }

        if (view is TextView) {
            view.setTextColor(Color.BLACK)
            // 6 英寸 300PPI 上看小字很吃力，最小字号抬到 15sp
            val scaled = view.resources.displayMetrics.scaledDensity
            if (scaled > 0f && view.textSize / scaled < 15f) view.setTextSize(15f)
            // 去掉文字阴影 / 发光，避免灰阶下发虚
            view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        if (view is SeekBar) {
            try {
                view.progressDrawable?.setTint(Color.BLACK)
                view.thumb?.setTint(Color.BLACK)
            } catch (_: Throwable) {
                // 某些 ROM 的 SeekBar drawable 不支持 tint，忽略
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
    }
}
