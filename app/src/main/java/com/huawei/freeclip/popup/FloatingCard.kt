package com.huawei.freeclip.popup

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * 悬浮窗卡片：从后台显示、位于屏幕底部、几秒后自动隐藏。
 *
 * v4.2 关键修复与约束：
 * 1) 宿主窗口高度 WRAP_CONTENT + Gravity.BOTTOM，只有「卡片大小」，
 *    绝不覆盖整屏 —— 修复「打开 App 后无法点击其他应用 / 无法清除后台」；
 * 2) 无卡片时窗口高度为 0 且带 FLAG_NOT_TOUCHABLE，触摸完全穿透，
 *    也不再维持全屏透明图层的持续合成 —— 避免影响其他应用与耗电剧增；
 * 3) 只在蓝牙连接 / 断开事件（由两个 Receiver 触发）时 show，平时宿主不产生任何绘制；
 * 4) 宿主窗口整个进程内只 addView 一次，show/hide 只增删卡片子视图，避免 Surface 反复重建闪屏；
 * 5) 电量到达用 [update] 原地刷新，不重建视图 / 不重放入场动画；
 * 6) gen 代次 + 身份校验，阻止过期回调误操作新卡片。
 */
internal object FloatingCard {
    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var windowManager: WindowManager? = null
    private var host: FrameLayout? = null          // 常驻宿主容器（整个进程只 addView 一次）
    private var hostParams: WindowManager.LayoutParams? = null

    private var currentCard: View? = null          // 当前卡片本体
    private var animators = mutableListOf<Animator>()
    private var gen = 0
    private var dismissGen = 0
    private val dismiss = Runnable {
        if (gen == dismissGen) hide()
    }

    fun canDraw(context: Context): Boolean =
        Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)

    /** 当前是否有一张卡片正在显示（供状态跟踪判断该原地更新还是重新弹出）。 */
    fun isShowing(): Boolean = currentCard != null

    /** 确保宿主窗口存在（整个进程生命周期内只 addView 一次）。 */
    private fun ensureHost(context: Context): FrameLayout? {
        host?.let { return it }
        val ctx = context.applicationContext
        val wm = ctx.getSystemService(WindowManager::class.java) ?: return null
        val h = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
            setOnClickListener { hide() }
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        // 关键：高度 WRAP_CONTENT，窗口只有卡片大小，绝不覆盖整屏。
        // 初始带 FLAG_NOT_TOUCHABLE，空闲时触摸完全穿透到下层应用。
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM }
        wm.addView(h, params)
        appContext = ctx
        windowManager = wm
        hostParams = params
        host = h
        return h
    }

    /**
     * 同步宿主窗口状态：卡片显示时可交互（高度随内容撑开、可点击关闭）；
     * 无卡片时不可触摸（高度 0、FLAG_NOT_TOUCHABLE），完全不影响其他应用。
     * 用 post 让 add/remove 子视图后的测量先完成，再触发窗口 relayout。
     */
    private fun syncHost(interactive: Boolean) {
        val target = host ?: return
        target.post {
            val wm = windowManager ?: return@post
            val p = hostParams ?: return@post
            if (interactive) {
                p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            runCatching { wm.updateViewLayout(target, p) }
        }
    }

    fun show(
        context: Context, name: String, battery: Battery?,
        autoHideMs: Long = 8_000L,
        subtitle: String = "已连接",
        inCase: Boolean = false,
    ) {
        main.post {
            if (!canDraw(context)) {
                XposedLog.i("FloatingCard: no overlay permission")
                return@post
            }
            val myGen = ++gen
            val h = ensureHost(context) ?: run {
                XposedLog.i("FloatingCard: ensureHost failed")
                return@post
            }

            // 清掉上一张卡片（只移除子视图，不动宿主窗口），取消残留动画/定时器
            clearCard()

            try {
                val card = CardViewFactory.build(
                    context, name,
                    battery?.left?.effectiveLevel(true) ?: -1, battery?.left?.charging ?: false || inCase,
                    battery?.right?.effectiveLevel(true) ?: -1, battery?.right?.charging ?: false || inCase,
                    battery?.case?.effectiveLevel(false) ?: -1, battery?.case?.charging ?: false,
                    subtitle = subtitle,
                )
                // 挂载前设好入场初态，避免首帧不透明闪现
                card.alpha = 0f
                card.translationY = CardViewFactory.dp(context, 84).toFloat()

                val lp = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM,
                ).apply {
                    leftMargin = CardViewFactory.dp(context, 16)
                    rightMargin = CardViewFactory.dp(context, 16)
                    bottomMargin = CardViewFactory.dp(context, 28)
                }
                h.addView(card, lp)
                currentCard = card
                syncHost(interactive = true)
                startEntranceAnim(card, myGen)
                scheduleDismiss(myGen, autoHideMs)
                XposedLog.i("FloatingCard: shown gen=$myGen autoHide=${autoHideMs}ms")
            } catch (t: Throwable) {
                XposedLog.i("FloatingCard: FAILED ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }

    /** 电量读取完成后调用：在当前卡片上原地更新数字/电量条/标签，不重建、不重放动画。 */
    fun update(battery: Battery?, autoHideMs: Long = 8_000L, inCase: Boolean = false) {
        main.post {
            val card = currentCard
            if (card == null || host == null) {
                XposedLog.i("FloatingCard: update skipped, card already gone")
                return@post
            }
            val myGen = gen
            updateCell(card, 0, "左耳", battery?.left?.effectiveLevel(true) ?: -1, (battery?.left?.charging ?: false) || inCase, myGen)
            updateCell(card, 1, "右耳", battery?.right?.effectiveLevel(true) ?: -1, (battery?.right?.charging ?: false) || inCase, myGen)
            updateCell(card, 2, "充电盒", battery?.case?.effectiveLevel(false) ?: -1, battery?.case?.charging ?: false, myGen)
            scheduleDismiss(myGen, autoHideMs)
            XposedLog.i("FloatingCard: battery updated in place gen=$myGen")
        }
    }

    private fun updateCell(card: View, index: Int, label: String, level: Int, charging: Boolean, myGen: Int) {
        val pct = card.findViewWithTag<View>(CardViewFactory.pctTag(index))
        if (pct is TextView) pct.text = if (level >= 0) "$level%" else "--"

        val lab = card.findViewWithTag<View>(CardViewFactory.labelTag(index))
        if (lab is TextView) lab.text = if (charging && level >= 0) "$label · 充电中" else label

        val bar = card.findViewWithTag<View>(CardViewFactory.barTag(index)) ?: return
        val ctx = bar.context
        val color = when {
            level in 0..20 -> ColorRed
            charging -> ColorGreenCharging
            else -> ColorGreen
        }
        (bar.background as? android.graphics.drawable.GradientDrawable)?.setColor(color)
        val lp = bar.layoutParams as? FrameLayout.LayoutParams ?: return
        val target = if (level >= 0) (CardViewFactory.dp(ctx, 60) * level / 100f).toInt().coerceAtLeast(CardViewFactory.dp(ctx, 4)) else 0
        val from = lp.width
        if (from == target) return
        ValueAnimator.ofInt(from, target).apply {
            duration = 420
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { a ->
                if (gen == myGen && bar.isAttachedToWindow) {
                    bar.layoutParams = (bar.layoutParams as FrameLayout.LayoutParams).apply {
                        width = a.animatedValue as Int
                    }
                    bar.requestLayout()
                }
            }
            start()
        }.also { animators += it }
    }

    private val ColorRed get() = android.graphics.Color.parseColor("#FF453A")
    private val ColorGreen get() = android.graphics.Color.parseColor("#34C759")
    private val ColorGreenCharging get() = android.graphics.Color.parseColor("#30D158")

    private fun scheduleDismiss(myGen: Int, delay: Long) {
        main.removeCallbacks(dismiss)
        dismissGen = myGen
        main.postDelayed(dismiss, delay)
    }

    /** 卡片滑入淡入 + 产品图错落浮动 + 电量条展开。 */
    private fun startEntranceAnim(card: View, myGen: Int) {
        card.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(440)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()

        val productTags = listOf(
            CardViewFactory.TAG_ICON_LEFT,
            CardViewFactory.TAG_ICON_RIGHT,
            CardViewFactory.TAG_ICON_CASE,
        )
        productTags.forEachIndexed { index, tag ->
            val iv = card.findViewWithTag<View>(tag)
            if (iv is ImageView) {
                animators += animateProductIcon(
                    iv, card.context,
                    floatDp = 5,
                    delay = 120 + index * 80L,
                    duration = 2_400L + index * 180L,
                    myGen = myGen,
                )
            }
        }

        findBars(card).forEach { bar ->
            val target = (bar.layoutParams as? FrameLayout.LayoutParams)?.width ?: bar.width
            if (target > 0) {
                bar.layoutParams = (bar.layoutParams as FrameLayout.LayoutParams).apply { width = 1 }
                bar.requestLayout()
                ValueAnimator.ofInt(1, target).apply {
                    duration = 700
                    startDelay = 240
                    interpolator = DecelerateInterpolator(1.5f)
                    addUpdateListener { anim ->
                        if (gen == myGen && bar.isAttachedToWindow) {
                            bar.layoutParams = (bar.layoutParams as FrameLayout.LayoutParams).apply {
                                width = anim.animatedValue as Int
                            }
                            bar.requestLayout()
                        }
                    }
                    start()
                }.also { animators += it }
            }
        }
    }

    /** 单个产品图动画：入场回弹 + 持续浮动 + 呼吸；张力温和，避免放大越界被裁。 */
    private fun animateProductIcon(
        icon: ImageView,
        context: Context,
        floatDp: Int,
        delay: Long,
        duration: Long = 2_400L,
        myGen: Int,
    ): List<Animator> {
        val floatAnim = ObjectAnimator.ofFloat(
            icon, "translationY", 0f, -CardViewFactory.dp(context, floatDp).toFloat(), 0f,
        ).apply {
            this.duration = duration
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator(1.2f)
        }
        val breatheAnim = ObjectAnimator.ofFloat(icon, "scaleX", 1f, 1.03f, 1f).apply {
            this.duration = duration
            repeatCount = ValueAnimator.INFINITE
        }
        val breatheAnimY = ObjectAnimator.ofFloat(icon, "scaleY", 1f, 1.03f, 1f).apply {
            this.duration = duration
            repeatCount = ValueAnimator.INFINITE
        }
        icon.pivotX = icon.width / 2f
        icon.pivotY = icon.height / 2f
        icon.scaleX = 0.62f
        icon.scaleY = 0.62f
        icon.alpha = 0f
        icon.animate()
            .scaleX(1f).scaleY(1f).alpha(1f)
            .setStartDelay(delay)
            .setDuration(440)
            .setInterpolator(OvershootInterpolator(0.6f))
            .withEndAction {
                if (gen == myGen && icon.isAttachedToWindow) {
                    floatAnim.start()
                    breatheAnim.start()
                    breatheAnimY.start()
                }
            }
            .start()
        return listOf(floatAnim, breatheAnim, breatheAnimY)
    }

    private fun findBars(view: View): List<View> {
        val result = mutableListOf<View>()
        val tag = view.tag as? String
        if (tag == CardViewFactory.TAG_BAR_FILL || tag?.startsWith("freeclip_bar_") == true) {
            result += view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) result += findBars(view.getChildAt(i))
        }
        return result
    }

    fun hide() {
        main.post {
            val card = currentCard ?: return@post
            val myGen = gen
            main.removeCallbacks(dismiss)
            cancelAnimators()
            cancelViewAnimators(card)
            // 在同一个已挂载视图上淡出下滑；结束只移除卡片子视图，宿主窗口保留但转为不可触摸
            card.animate()
                .alpha(0f)
                .translationY(CardViewFactory.dp(card.context, 56).toFloat())
                .setDuration(200)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    if (gen == myGen && currentCard === card) clearCard()
                }
                .start()
        }
    }

    private fun cancelAnimators() {
        animators.forEach { runCatching { it.cancel() } }
        animators.clear()
    }

    private fun cancelViewAnimators(view: View) {
        view.animate().cancel()
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) cancelViewAnimators(view.getChildAt(i))
        }
    }

    /** 移除当前卡片子视图并取消其动画；宿主窗口收缩为 0 并设为不可触摸。 */
    private fun clearCard() {
        main.removeCallbacks(dismiss)
        cancelAnimators()
        currentCard?.let { card ->
            cancelViewAnimators(card)
            (card.parent as? ViewGroup)?.removeView(card)
        }
        currentCard = null
        // 空闲状态：高度随内容变为 0，且 FLAG_NOT_TOUCHABLE —— 触摸完全穿透、无绘制开销
        syncHost(interactive = false)
    }
}
